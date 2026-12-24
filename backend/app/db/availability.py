"""Classify database exceptions as availability failures (TECHNICAL_DESIGN §C2.5).

Only a genuine availability or connectivity failure that prevented the operation maps to
``503 SERVICE_UNAVAILABLE``. Integrity violations, programming errors, data errors and
unrecognised operational errors are *not* availability failures: SQLite reports SQL
syntax errors and missing tables as ``OperationalError``, so the exception class alone
is never the signal.

PostgreSQL support is classified from simulated driver errors only; it has not been
exercised against a live PostgreSQL server (DEVELOPMENT_PLAN, future validation).
"""

from sqlalchemy import exc as sa_exc

# SQLite primary result codes (``sqlite_errorcode & 0xFF``). Matching the primary code
# also covers each one's extended codes (``SQLITE_IOERR_WRITE``, ``SQLITE_BUSY_TIMEOUT``…).
SQLITE_UNAVAILABLE_PRIMARY_CODES: dict[int, str] = {
    5: "SQLITE_BUSY",  # "database is locked"
    6: "SQLITE_LOCKED",
    10: "SQLITE_IOERR",
    13: "SQLITE_FULL",
    14: "SQLITE_CANTOPEN",
}

# PostgreSQL SQLSTATE values; the whole class 08 (connection exception) also qualifies.
POSTGRESQL_UNAVAILABLE_SQLSTATES = frozenset(
    {
        "53300",  # too_many_connections
        "57P01",  # admin_shutdown
        "57P02",  # crash_shutdown
        "57P03",  # cannot_connect_now
        "55P03",  # lock_not_available
    }
)
POSTGRESQL_UNAVAILABLE_CLASSES = frozenset({"08"})


def _sqlite_unavailable(orig: object) -> bool:
    code = getattr(orig, "sqlite_errorcode", None)
    return isinstance(code, int) and (code & 0xFF) in SQLITE_UNAVAILABLE_PRIMARY_CODES


def _postgresql_unavailable(orig: object) -> bool:
    # psycopg 3 exposes ``sqlstate``; psycopg2 exposes ``pgcode``.
    state = getattr(orig, "sqlstate", None) or getattr(orig, "pgcode", None)
    if not isinstance(state, str) or len(state) != 5:
        return False
    return state in POSTGRESQL_UNAVAILABLE_SQLSTATES or state[:2] in POSTGRESQL_UNAVAILABLE_CLASSES


def is_database_unavailable(exc: BaseException) -> bool:
    """True when ``exc`` is a recognised database availability/connectivity failure."""
    if isinstance(exc, sa_exc.TimeoutError):  # no pooled connection within the pool timeout
        return True
    if not isinstance(exc, sa_exc.DBAPIError):
        return False
    if exc.connection_invalidated:  # the dialect detected a dropped connection
        return True
    if isinstance(exc, sa_exc.OperationalError):
        return _sqlite_unavailable(exc.orig) or _postgresql_unavailable(exc.orig)
    return False


def describe(exc: BaseException) -> str:
    """Log-safe description: exception type and classification, never SQL or parameters."""
    kind = "unavailable" if is_database_unavailable(exc) else "error"
    return f"{type(exc).__name__} ({kind})"
