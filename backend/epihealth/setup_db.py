"""Makes the zones table. Run it once for a new database:

uv run --env-file .env python -m epihealth.setup_db
"""

import os

import psycopg

from .postgis import make_table


def main() -> str:
    url = os.environ.get("EPIHEALTH_DATABASE_URL", "").strip()
    if not url:
        raise SystemExit("EPIHEALTH_DATABASE_URL is not set. See .env.example.")
    try:
        made = make_table(url)
    except ValueError as error:
        raise SystemExit(str(error)) from None
    except psycopg.errors.UndefinedObject:
        raise SystemExit("Run CREATE EXTENSION postgis in this database first.") from None
    except psycopg.Error as error:
        raise SystemExit(f"The database can't be used: {type(error).__name__}.") from None
    return "Made a new, empty zones table." if made else "The zones table is already there."


if __name__ == "__main__":
    print(main())
