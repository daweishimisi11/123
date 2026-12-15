package com.av123.video.data.db

import androidx.room.RoomDatabase
import androidx.room.withTransaction

/**
 * 多步/多表数据库写入的事务执行器。
 * 生产环境注入基于 [RoomDatabase.withTransaction] 的实现，保证中途异常时整体回滚；
 * 纯 Fake DAO 单元测试可使用默认的直接执行实现。
 */
fun interface DbTransactionRunner {
    suspend fun run(block: suspend () -> Unit)

    companion object {
        /** 直接执行、不做事务包装的默认实现 */
        val Direct: DbTransactionRunner = DbTransactionRunner { block -> block() }
    }
}

/** 创建绑定到 Room 数据库的事务执行器 */
fun RoomDatabase.transactionRunner(): DbTransactionRunner =
    DbTransactionRunner { block -> withTransaction { block() } }
