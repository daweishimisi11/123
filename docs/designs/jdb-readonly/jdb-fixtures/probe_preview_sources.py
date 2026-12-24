import io, json, re, time
from urllib.parse import urljoin, urlparse, quote
import requests
from bs4 import BeautifulSoup
from PIL import Image

UA_CHROME = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
UA_OKHTTP = "okhttp/4.12.0"
UA_DART = "Dart/3.5 (dart:io)"

def norm_compare(s):
    return re.sub(r'[^a-z0-9]', '', str(s or '').lower())

def lookup_code(code):
    m = re.match(r'^(?:FC2[-_\s]?(?:PPV[-_\s]?)?|PPV[-_\s]?)(\d{6,9})$', code.strip(), re.I)
    return m.group(1) if m else code.strip()

def is_code_matched(text, code):
    n = norm_compare(lookup_code(code))
    return bool(n) and n in norm_compare(text)

def is_detail_matched(html, url, code):
    soup = BeautifulSoup(html, 'html.parser')
    title = soup.title.string if soup.title and soup.title.string else ''
    heads = ' '.join(h.get_text() for h in soup.select('title, h1, h2, h3, .entry-title, .movie-title, .post-title'))
    body = soup.get_text()[:5000]
    return is_code_matched(' '.join([url, title, heads, body]), code)

def img_info(session, url, headers=None):
    try:
        r = session.get(url, headers=headers or {}, timeout=15)
        info = {'status': r.status_code, 'len': len(r.content), 'ctype': r.headers.get('content-type', '')}
        try:
            im = Image.open(io.BytesIO(r.content))
            info['size'] = im.size
            info['format'] = im.format
        except Exception as e:
            info['decode_err'] = str(e)[:60]
        return info
    except Exception as e:
        return {'err': str(e)[:100]}

def probe_javfree(code):
    s = requests.Session()
    s.headers.update({'User-Agent': UA_CHROME})
    e = lookup_code(code)
    out = {'code': e}
    try:
        r = s.get(f'https://javfree.me/search/{quote(e)}', timeout=15)
        out['search_status'] = r.status_code
        soup = BeautifulSoup(r.text, 'html.parser')
        link = None
        for a in soup.select('.entry-title > a'):
            if is_code_matched((a.get('href') or '') + ' ' + a.get_text(), e):
                link = a.get('href') or urljoin(r.url, a.get('href') or '')
                break
        out['detail_url'] = link
        if not link:
            out['title'] = soup.title.string if soup.title else ''
            return out
        r2 = s.get(link, timeout=15)
        if not is_detail_matched(r2.text, link, e):
            out['detail_matched'] = False
            return out
        soup2 = BeautifulSoup(r2.text, 'html.parser')
        cands = []
        for img in soup2.select('p > img[src]'):
            u = urljoin(link, img.get('src')).replace('http:', 'https:', 1)
            path = u.split('?')[0]
            num = bool(re.match(r'^\d{6,9}$', e))
            pat_ok = (re.search(r'-(?:1080p|demosaic)\.(?:jpe?g|png|webp)$', path, re.I)
                      or (num and re.search(rf'{re.escape(e)}_\d+\.(?:jpe?g|png|webp)$', path, re.I)))
            if is_code_matched(path, e) and pat_ok:
                cands.append(u)
        chosen = (next((u for u in cands if '-1080p.' in u.lower()), None)
                  or next((u for u in cands if '-demosaic.' in u.lower()), None)
                  or next((u for u in cands if re.search(r'_1\.(jpe?g|png|webp)$', u, re.I)), None))
        out['candidates'] = len(cands)
        out['img_url'] = chosen
        if chosen:
            out['img_no_ref_browser_ua'] = img_info(s, chosen)
            out['img_no_ref_okhttp_ua'] = img_info(s, chosen, {'User-Agent': UA_OKHTTP})
    except Exception as ex:
        out['err'] = str(ex)
    return out

def probe_projectjav(code):
    s = requests.Session()
    h = {'User-Agent': UA_CHROME, 'Accept': 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8', 'Accept-Language': 'zh-CN,zh;q=0.9,en;q=0.8'}
    s.headers.update(h)
    e = lookup_code(code)
    out = {'code': e}
    try:
        a = f'https://projectjav.com/?searchTerm={quote(e)}'
        r = s.get(a, timeout=15)
        out['search_status'] = r.status_code
        out['final_url'] = r.url
        soup = BeautifulSoup(r.text, 'html.parser')
        detail = r.url if '/movie/' in urlparse(r.url).path else None
        if not detail:
            links = [{'href': a_el.get('href') or '', 'text': a_el.get_text()} for a_el in soup.select('a[href*="/movie/"]')]
            match = next((x for x in links if is_code_matched(x['href'] + ' ' + x['text'], e)), None)
            out['n_movie_links'] = len(links)
            if match:
                detail = match['href'] if match['href'].startswith('http') else urljoin('https://projectjav.com', match['href'])
        out['detail_url'] = detail
        if not detail:
            out['title'] = soup.title.string if soup.title else ''
            return out
        r2 = r if r.url == detail else s.get(detail, timeout=15)
        out['detail_matched'] = is_detail_matched(r2.text, detail, e)
        soup2 = BeautifulSoup(r2.text, 'html.parser')
        a_el = None
        for el in soup2.select('.col-md-12.thumbnail a[data-featherlight="image"], .thumbnail a[data-featherlight="image"]'):
            ctx = el.get('href', '') + str(el) + (str(el.find_parent(class_='thumbnail')) if el.find_parent(class_='thumbnail') else '') + detail
            if is_code_matched(ctx, e):
                a_el = el
                break
        img_url = None
        if a_el is not None:
            href = a_el.get('href') or ''
            if href:
                img_url = urljoin(detail, href).replace('http:', 'https:', 1)
            else:
                im = a_el.find('img')
                if im and im.get('src'):
                    img_url = urljoin(detail, im['src'].split('?')[0])
        out['img_url'] = img_url
        if img_url:
            out['img_with_ref'] = img_info(s, img_url, {'Referer': 'https://projectjav.com/', 'User-Agent': UA_CHROME})
            out['img_no_ref_browser_ua'] = img_info(s, img_url, {'User-Agent': UA_CHROME})
            out['img_no_ref_okhttp_ua'] = img_info(s, img_url, {'User-Agent': UA_OKHTTP})
    except Exception as ex:
        out['err'] = str(ex)
    return out

def probe_javstore(code):
    s = requests.Session()
    s.headers.update({'User-Agent': UA_CHROME})
    e = lookup_code(code)
    out = {'code': e}
    try:
        t = re.sub(r'^fc2-?', '', e, flags=re.I).replace('-', '').lower()
        a = f'https://javstore.net/search?q={quote(e)}'
        r = s.get(a, timeout=15)
        out['search_status'] = r.status_code
        soup = BeautifulSoup(r.text, 'html.parser')
        cands = []
        for l in soup.select('a[href*="/"]'):
            c = l.get('href')
            if not c or (c.startswith('http') and 'javstore.net' not in c):
                continue
            d = urlparse(urljoin(a, c))
            if d.hostname != 'javstore.net' or d.path.startswith('/search'):
                continue
            last = (d.path.split('/')[-1]).lower().replace('-', '')
            if (d.path.endswith('.html') or re.match(r'^/\d+[-/]', d.path)) and t in last:
                u = d.geturl()
                if u not in cands:
                    cands.append(u)
        out['n_cands'] = len(cands)
        for u in cands[:3]:
            r2 = s.get(u, timeout=15)
            if not is_detail_matched(r2.text, u, e):
                continue
            soup2 = BeautifulSoup(r2.text, 'html.parser')
            found = None
            for al in soup2.find_all('a'):
                if 'CLICK HERE' in al.get_text():
                    found = urljoin(u, al.get('href') or '')
                    break
            if not found:
                im = soup2.select_one('img[src*="_s.jpg"]')
                if im:
                    src = im.get('src')
                    found = urljoin(u, src).replace('_s.jpg', '_l.jpg')
            if found:
                found = found.replace('http:', 'https:', 1)
                out['detail_url'] = u
                out['img_url'] = found
                out['img_browser_ua'] = img_info(s, found, {'User-Agent': UA_CHROME, 'Referer': u})
                out['img_okhttp_ua'] = img_info(s, found, {'User-Agent': UA_OKHTTP, 'Referer': u})
                return out
        out['title'] = soup.title.string if soup.title else ''
    except Exception as ex:
        out['err'] = str(ex)
    return out

def probe_javdb_web(code):
    s = requests.Session()
    s.headers.update({'User-Agent': UA_CHROME, 'Accept-Language': 'zh-CN,zh;q=0.9,en;q=0.8'})
    out = {'code': code}
    try:
        r = s.get('https://javdb.com/search', params={'q': code, 'f': 'all'}, timeout=15)
        out['search_status'] = r.status_code
        soup = BeautifulSoup(r.text, 'html.parser')
        href = None
        for st in soup.select('.video-title strong'):
            if st.get_text(strip=True).upper().replace('-', '') == code.upper().replace('-', ''):
                href = st.find_parent('a')['href']
                break
        if not href and soup.select_one('.item a[href^="/v/"]'):
            href = soup.select_one('.item a[href^="/v/"]')['href']
        out['hash_href'] = href
        if not href:
            return out
        detail_url = urljoin('https://javdb.com', href)
        r2 = s.get(detail_url, timeout=15)
        out['detail_status'] = r2.status_code
        soup2 = BeautifulSoup(r2.text, 'html.parser')
        tiles = soup2.select('.preview-images .tile-item')
        items = []
        for t_el in tiles[:4]:
            u = t_el.get('href') or ''
            im = t_el.select_one('img')
            src = im.get('src') if im else ''
            items.append((urljoin(detail_url, u), urljoin(detail_url, src or '')))
        out['n_stills'] = len(tiles)
        out['sample_items'] = items[:3]
        if items:
            full_u, thumb_u = items[0]
            # test rewriting to c0.jdbstatic.com if needed
            for label, u in [('full_raw', full_u), ('thumb_raw', thumb_u)]:
                p = urlparse(u)
                c0 = f'https://c0.jdbstatic.com{p.path}'
                out[label + '_raw_okhttp'] = img_info(s, u, {'User-Agent': UA_OKHTTP})
                out[label + '_c0_browser'] = img_info(s, c0, {'User-Agent': UA_CHROME})
                out[label + '_c0_okhttp'] = img_info(s, c0, {'User-Agent': UA_OKHTTP})
    except Exception as ex:
        out['err'] = str(ex)
    return out

if __name__ == '__main__':
    res = {}
    for code in ['SNIS-229', 'IPZZ-001']:
        res[code] = {
            'javfree': probe_javfree(code),
            'projectjav': probe_projectjav(code),
            'javstore': probe_javstore(code),
            'javdb_web': probe_javdb_web(code),
        }
        print(code, json.dumps(res[code], ensure_ascii=False, indent=1))
    # FC2 test
    res['fc2'] = {
        'javfree': probe_javfree('FC2-PPV-4790000'),
        'projectjav': probe_projectjav('FC2-PPV-4790000'),
        'javstore': probe_javstore('FC2-PPV-4790000'),
    }
    print('FC2', json.dumps(res['fc2'], ensure_ascii=False, indent=1))
    import pathlib
    out_path = pathlib.Path(__file__).with_name('preview-probe-results.local.json')
    with open(out_path, 'w', encoding='utf-8') as f:
        json.dump(res, f, ensure_ascii=False, indent=2)
