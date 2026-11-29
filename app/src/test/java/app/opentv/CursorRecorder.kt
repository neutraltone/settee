/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.database.AbstractWindowedCursor
import android.database.Cursor
import android.database.CursorWrapper
import android.os.CancellationSignal
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.SupportSQLiteQuery
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import java.util.Collections

/**
 * An `openHelperFactory` for a test's Room database that records every query's cursor: its SQL,
 * how many rows were read from it, and whether they all came from its first cursor window. A query
 * callback only hears the SQL, which can't tell a page from a whole-library read.
 *
 * ```
 * val cursors = CursorRecorder()
 * val db = Room.inMemoryDatabaseBuilder(context, OpenTvDatabase::class.java).openHelperFactory(cursors).build()
 * ...
 * assertThat(cursors.reads().maxOf { it.rows }).isAtMost(pageSize)
 * ```
 */
class CursorRecorder(private val delegate: SupportSQLiteOpenHelper.Factory = FrameworkSQLiteOpenHelperFactory()) :
    SupportSQLiteOpenHelper.Factory {

    /** One query's cursor, recorded when it was closed. */
    data class Read(
        val sql: String,
        /** How many rows were read: one past the furthest position the cursor reached. */
        val rows: Int,
        /**
         * For a windowed cursor, whether its window still started at row 0 after the last row was
         * read, so no row needed a second window; null for a cursor without a window.
         */
        val oneWindow: Boolean?,
    )

    private val reads: MutableList<Read> = Collections.synchronizedList(mutableListOf())

    /** The cursors closed so far, oldest first. */
    fun reads(): List<Read> = synchronized(reads) { reads.toList() }

    /** Forgets what has been recorded, such as a test's seeding. */
    fun clear() = reads.clear()

    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper =
        RecordingHelper(delegate.create(configuration))

    private inner class RecordingHelper(private val helper: SupportSQLiteOpenHelper) :
        SupportSQLiteOpenHelper by helper {
        override val writableDatabase: SupportSQLiteDatabase
            get() = RecordingDatabase(helper.writableDatabase)
        override val readableDatabase: SupportSQLiteDatabase
            get() = RecordingDatabase(helper.readableDatabase)
    }

    private inner class RecordingDatabase(private val db: SupportSQLiteDatabase) : SupportSQLiteDatabase by db {
        override fun query(query: String): Cursor = Recording(db.query(query), query)

        override fun query(query: String, bindArgs: Array<out Any?>): Cursor =
            Recording(db.query(query, bindArgs), query)

        override fun query(query: SupportSQLiteQuery): Cursor = Recording(db.query(query), query.sql)

        override fun query(query: SupportSQLiteQuery, cancellationSignal: CancellationSignal?): Cursor =
            Recording(db.query(query, cancellationSignal), query.sql)
    }

    private inner class Recording(private val cursor: Cursor, private val sql: String) : CursorWrapper(cursor) {
        private var rows = 0
        private var closed = false

        private fun reached(moved: Boolean): Boolean {
            if (moved) rows = maxOf(rows, position + 1)
            return moved
        }

        override fun moveToNext() = reached(super.moveToNext())

        override fun moveToPosition(position: Int) = reached(super.moveToPosition(position))

        override fun moveToFirst() = reached(super.moveToFirst())

        override fun moveToLast() = reached(super.moveToLast())

        override fun move(offset: Int) = reached(super.move(offset))

        override fun moveToPrevious() = reached(super.moveToPrevious())

        override fun close() {
            if (!closed) {
                closed = true
                val oneWindow = (cursor as? AbstractWindowedCursor)?.window?.let { it.startPosition == 0 }
                reads += Read(sql.trim(), rows, oneWindow)
            }
            super.close()
        }
    }
}
