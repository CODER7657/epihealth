"""Run as owner for new databases and upgrades. Set EPIHEALTH_APP_ROLE to grant
an existing unprivileged login access, then run the app with that login.

uv run --env-file .env python -m epihealth.setup_db
"""

import os

import psycopg
from psycopg import sql

from .postgis import SYNC_TABLE, WAIT_SECONDS, make_table


def main() -> str:
    url = os.environ.get("EPIHEALTH_DATABASE_URL", "").strip()
    if not url:
        raise SystemExit("EPIHEALTH_DATABASE_URL is not set. See .env.example.")
    try:
        made = make_table(url)
        with psycopg.connect(url, connect_timeout=WAIT_SECONDS) as db:
            db.execute(SYNC_TABLE)
            db.execute(
                "ALTER TABLE sync_spaces ALTER COLUMN version DROP DEFAULT,"
                " ALTER COLUMN read_aloud DROP DEFAULT, ALTER COLUMN picture_3d DROP DEFAULT,"
                " ALTER COLUMN dial_clicks DROP DEFAULT, ALTER COLUMN language DROP DEFAULT"
            )
            role = os.environ.get("EPIHEALTH_APP_ROLE", "").strip()
            if role:
                login = sql.Identifier(role)
                db.execute(sql.SQL("GRANT USAGE ON SCHEMA public TO {}").format(login))
                db.execute(sql.SQL(
                    "GRANT SELECT, INSERT, UPDATE (ended_at, ended_by) ON zones TO {}"
                ).format(login))
                db.execute(sql.SQL(
                    "GRANT SELECT, INSERT, DELETE,"
                    " UPDATE (version, read_aloud, picture_3d, dial_clicks, language, last_used)"
                    " ON sync_spaces TO {}"
                ).format(login))
    except ValueError as error:
        raise SystemExit(str(error)) from None
    except psycopg.errors.UndefinedObject:
        raise SystemExit("Run CREATE EXTENSION postgis in this database first.") from None
    except psycopg.Error as error:
        raise SystemExit(f"The database can't be used: {type(error).__name__}.") from None
    zones = "Made a new, empty zones table." if made else "The zones table is already there."
    return zones + " Sync table ready."


if __name__ == "__main__":
    print(main())
