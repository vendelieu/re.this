package eu.vendeli.rethis.providers

import eu.vendeli.rethis.shared.types.CommandRequest
import eu.vendeli.rethis.types.common.Address
import eu.vendeli.rethis.types.common.RConnection
import kotlinx.io.Buffer
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.InvocationKind
import kotlin.contracts.contract

abstract class ConnectionProvider {
    abstract val node: Address

    abstract suspend fun execute(request: CommandRequest): Buffer

    abstract fun close()

    abstract suspend fun borrowConnection(): RConnection
    abstract suspend fun releaseConnection(conn: RConnection)
    abstract fun disposeConnection(conn: RConnection)
    abstract fun hasSpareConnection(): Boolean

    override fun equals(other: Any?): Boolean = node == (other as? ConnectionProvider)?.node
    override fun hashCode(): Int = node.hashCode()
}

internal suspend inline fun <R> withConn(
    provider: ConnectionProvider,
    conn: RConnection? = null,
    block: (RConnection) -> R,
): R {
    if (conn != null) return block(conn)
    return provider.withConnection(block)
}

/**
 * Runs [block] on a borrowed connection. The connection is released when [block] returns and disposed when it
 * throws (transport failure, timeout, cancellation). A server error reply is returned by `doRequest` as data and
 * raised later by the codec, so it never reaches the catch below and does not cost the connection.
 */
@OptIn(ExperimentalContracts::class)
internal suspend inline fun <R> ConnectionProvider.withConnection(block: (RConnection) -> R): R {
    contract {
        callsInPlace(block, InvocationKind.EXACTLY_ONCE)
    }
    var exception: Throwable? = null
    val conn = borrowConnection()
    try {
        return block(conn)
    } catch (e: Throwable) {
        exception = e
        throw e
    } finally {
        this.closeFinally(conn, exception)
    }
}

private suspend fun ConnectionProvider.closeFinally(connection: RConnection, cause: Throwable?): Unit = when {
    cause == null -> {
        releaseConnection(connection)
    }

    else -> {
        try {
            disposeConnection(connection)
        } catch (closeException: Throwable) {
            cause.addSuppressed(closeException)
        }
    }
}
