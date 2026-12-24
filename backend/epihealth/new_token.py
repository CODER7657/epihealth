"""Makes a token for an official: python -m epihealth.new_token "Name" """

import secrets
import sys

from .auth import token_hash


def main() -> None:
    name = " ".join(sys.argv[1:]).strip()
    if not name or "," in name or ":" in name:
        sys.exit('Usage: python -m epihealth.new_token "Name" (no commas or colons)')
    token = secrets.token_urlsafe(32)
    print(f"Give this token to {name}. It is shown only once:\n{token}\n")
    print(f"Add this to EPIHEALTH_OFFICIALS in .env:\n{name}:{token_hash(token)}")


if __name__ == "__main__":
    main()
