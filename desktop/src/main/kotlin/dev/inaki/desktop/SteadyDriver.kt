package dev.inaki.desktop

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * The SQLite of [real], whose connections wait for the answer they are giving before they close.
 *
 * Room closes them without looking whether a query is using them. What SQLite had in use is freed
 * then, and touching it ends the whole process instead of failing. What is asked after the close
 * fails, or is still answered: SQLite keeps a closed connection for the statements left in it.
 */
internal class SteadyDriver(private val real: SQLiteDriver) : SQLiteDriver {
    override val hasConnectionPool get() = real.hasConnectionPool

    override fun open(fileName: String): SQLiteConnection = SteadyConnection(real.open(fileName))
}

private class SteadyConnection(private val real: SQLiteConnection) : SQLiteConnection {
    /** Also for its statements. Only one query uses a connection at a time: it is free but on closing. */
    private val inUse = ReentrantLock()

    override fun inTransaction() = inUse.withLock { real.inTransaction() }

    override fun prepare(sql: String): SQLiteStatement = inUse.withLock { SteadyStatement(real.prepare(sql), inUse) }

    override fun close() = inUse.withLock { real.close() }
}

/** What is not here goes, by its default, through what is. */
private class SteadyStatement(private val real: SQLiteStatement, private val inUse: ReentrantLock) : SQLiteStatement {
    override fun bindBlob(index: Int, value: ByteArray) = inUse.withLock { real.bindBlob(index, value) }

    override fun bindDouble(index: Int, value: Double) = inUse.withLock { real.bindDouble(index, value) }

    override fun bindLong(index: Int, value: Long) = inUse.withLock { real.bindLong(index, value) }

    override fun bindText(index: Int, value: String) = inUse.withLock { real.bindText(index, value) }

    override fun bindNull(index: Int) = inUse.withLock { real.bindNull(index) }

    override fun getBlob(index: Int) = inUse.withLock { real.getBlob(index) }

    override fun getDouble(index: Int) = inUse.withLock { real.getDouble(index) }

    override fun getLong(index: Int) = inUse.withLock { real.getLong(index) }

    override fun getText(index: Int) = inUse.withLock { real.getText(index) }

    override fun isNull(index: Int) = inUse.withLock { real.isNull(index) }

    override fun getColumnCount() = inUse.withLock { real.getColumnCount() }

    override fun getColumnName(index: Int) = inUse.withLock { real.getColumnName(index) }

    override fun getColumnType(index: Int) = inUse.withLock { real.getColumnType(index) }

    override fun step() = inUse.withLock { real.step() }

    override fun reset() = inUse.withLock { real.reset() }

    override fun clearBindings() = inUse.withLock { real.clearBindings() }

    override fun close() = inUse.withLock { real.close() }
}
