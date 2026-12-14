/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.db

import android.database.Cursor
import android.os.CancellationSignal
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.SupportSQLiteQuery
import androidx.sqlite.db.SupportSQLiteStatement
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import java.util.concurrent.ConcurrentHashMap

/**
 * The last statement each thread started on the database, by the thread's name, so a slow Back's thread
 * samples can say what one of Room's pool threads was running (#820, ADR 0010). Only the statement's SQL,
 * as Room wrote it with `?` for each value: the values bound to it are never seen here.
 *
 * Recording is one map write per statement, whether Crash Reports are on or not; nothing reads the map
 * but a sample, which only Crash Reports take.
 *
 * Room's own `setQueryCallback` would hear the same statements, but it copies every statement's bound
 * values into a list and starts a coroutine to hand them over, on every statement the app runs.
 */
class StatementRecorder {
    private val started = ConcurrentHashMap<String, String>()

    /** The SQL of the last statement the thread called [threadName] started, if it has started one. */
    fun last(threadName: String): String? = started[threadName]

    /** Opens [delegate]'s databases so that each statement started on them is recorded. */
    fun factory(
        delegate: SupportSQLiteOpenHelper.Factory = FrameworkSQLiteOpenHelperFactory(),
    ): SupportSQLiteOpenHelper.Factory = object : SupportSQLiteOpenHelper.Factory {
        override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper =
            Helper(delegate.create(configuration))
    }

    private fun start(sql: String) {
        // Coroutines' debug mode, on in tests and debug builds, adds " @coroutine#<n>" to the name of a
        // thread while one runs on it: a sample names the thread without it.
        val name = Thread.currentThread().name
        val coroutine = name.indexOf(COROUTINE)
        started[if (coroutine < 0) name else name.substring(0, coroutine)] = sql
    }

    private inner class Helper(private val helper: SupportSQLiteOpenHelper) : SupportSQLiteOpenHelper by helper {
        @Volatile private var recording: Recording? = null

        override val writableDatabase: SupportSQLiteDatabase get() = recording(helper.writableDatabase)
        override val readableDatabase: SupportSQLiteDatabase get() = recording(helper.readableDatabase)

        // One wrapper per database the helper opens, not one each time Room asks for it.
        private fun recording(db: SupportSQLiteDatabase): Recording =
            recording?.takeIf { it.db === db } ?: Recording(db).also { recording = it }
    }

    private inner class Recording(val db: SupportSQLiteDatabase) : SupportSQLiteDatabase by db {
        override fun query(query: String): Cursor {
            start(query)
            return db.query(query)
        }

        override fun query(query: String, bindArgs: Array<out Any?>): Cursor {
            start(query)
            return db.query(query, bindArgs)
        }

        override fun query(query: SupportSQLiteQuery): Cursor {
            start(query.sql)
            return db.query(query)
        }

        override fun query(query: SupportSQLiteQuery, cancellationSignal: CancellationSignal?): Cursor {
            start(query.sql)
            return db.query(query, cancellationSignal)
        }

        override fun compileStatement(sql: String): SupportSQLiteStatement {
            start(sql)
            return db.compileStatement(sql)
        }

        override fun execSQL(sql: String) {
            start(sql)
            db.execSQL(sql)
        }

        override fun execSQL(sql: String, bindArgs: Array<out Any?>) {
            start(sql)
            db.execSQL(sql, bindArgs)
        }
    }

    private companion object {
        const val COROUTINE = " @coroutine#"
    }
}
