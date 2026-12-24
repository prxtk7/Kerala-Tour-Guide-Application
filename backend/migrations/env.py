"""Alembic environment for the Kerala Explorer backend.

- Database URL: ``sqlalchemy.url`` if explicitly set (tests), otherwise
  ``DATABASE_URL`` from the centralised settings (``app.core.config.DatabaseSettings``).
- Metadata: every model, registered through ``app.db.models``.
- SQLite: batch mode (``ALTER TABLE`` is limited on SQLite) and foreign-key
  enforcement OFF while migrating, because batch operations recreate tables and an
  enforced ``DROP TABLE`` would cascade-delete child rows. Integrity is verified with
  ``PRAGMA foreign_key_check`` afterwards. The application engine always enforces
  foreign keys (``app.db.session.create_db_engine``).
"""

from logging.config import fileConfig
from typing import Any

from alembic import context
from alembic.autogenerate.api import AutogenContext
from sqlalchemy import Connection, create_engine, pool

from app.core.config import load_database_settings
from app.db.models import Base
from app.db.types import UTCDateTime

config = context.config

if config.config_file_name is not None and config.attributes.get("configure_logger", True):
    fileConfig(config.config_file_name, disable_existing_loggers=False)

target_metadata = Base.metadata


def _database_url() -> str:
    # Database-only settings: migrations never need application secrets.
    return config.get_main_option("sqlalchemy.url") or load_database_settings().database_url


def _render_item(type_: str, obj: Any, autogen_context: AutogenContext) -> str | bool:
    """Render application TypeDecorators as their portable storage type.

    ``UTCDateTime`` only adds Python-side UTC handling; in the schema it is a plain
    ``DateTime(timezone=True)``. Rendering it that way keeps migration files free of
    application imports, so old migrations keep working if the type is refactored.
    """
    if type_ == "type" and isinstance(obj, UTCDateTime):
        return "sa.DateTime(timezone=True)"
    return False


def _configure(connection: Connection | None = None, url: str | None = None) -> None:
    is_sqlite = (connection.dialect.name if connection is not None else (url or "")).startswith(
        "sqlite"
    )
    context.configure(
        connection=connection,
        url=url,
        target_metadata=target_metadata,
        render_as_batch=is_sqlite,
        compare_type=True,
        render_item=_render_item,
        literal_binds=connection is None,
        dialect_opts={"paramstyle": "named"} if connection is None else {},
    )


def run_migrations_offline() -> None:
    """Emit SQL to stdout without a database connection (``alembic upgrade --sql``)."""
    _configure(url=_database_url())
    with context.begin_transaction():
        context.run_migrations()


def run_migrations_online() -> None:
    """Run migrations against the configured database."""
    engine = create_engine(_database_url(), poolclass=pool.NullPool)
    try:
        with engine.connect() as connection:
            is_sqlite = connection.dialect.name == "sqlite"
            if is_sqlite:
                connection.exec_driver_sql("PRAGMA foreign_keys=OFF")
                connection.commit()
            _configure(connection=connection)
            with context.begin_transaction():
                context.run_migrations()
            if is_sqlite:
                violations = connection.exec_driver_sql("PRAGMA foreign_key_check").fetchall()
                connection.commit()
                if violations:
                    raise RuntimeError(f"Foreign-key violations after migration: {violations}")
    finally:
        engine.dispose()


if context.is_offline_mode():
    run_migrations_offline()
else:
    run_migrations_online()
