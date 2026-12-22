"""Provision the local pilot's account file interactively. No fixed or default passwords."""
import argparse
import base64
import getpass
import hashlib
import json
import os
from pathlib import Path
import re
import secrets


def entry(org, username, role, scope, password):
    if not all(re.fullmatch("[a-zA-Z0-9_-]{1,40}", k) for k in (org, username)):
        raise ValueError("Use 1–40 ASCII letters, digits, '-' or '_'")
    if not 12 <= len(password) <= 128:
        raise ValueError("Choose a passphrase of 12–128 characters")
    salt = secrets.token_bytes(16)
    digest = hashlib.pbkdf2_hmac("sha256", password.encode(), salt, 600_000, dklen=32)
    return {"org": org, "username": username, "role": role, "scope": scope,
            "salt": base64.b64encode(salt).decode(), "digest": base64.b64encode(digest).decode()}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("org")
    parser.add_argument("username")
    parser.add_argument("role", choices=["MANAGER", "SALES", "ANALYST"])
    parser.add_argument("scope", choices=["ALL", "BIKE", "VAR", "WAREHOUSE"])
    parser.add_argument("--file", type=Path, default=Path(".state/accounts.json"))
    args = parser.parse_args()
    pw = getpass.getpass("New account password (12+ characters): ")
    if pw != getpass.getpass("Repeat password: "):
        parser.error("The passwords do not match")
    accounts = json.loads(args.file.read_text(encoding="utf-8")) if args.file.exists() else []
    accounts = [a for a in accounts if (a["org"], a["username"]) != (args.org, args.username)]
    accounts.append(entry(args.org, args.username, args.role, args.scope, pw))
    args.file.parent.mkdir(exist_ok=True, parents=True)
    tmp = args.file.with_suffix(".new")
    with os.fdopen(os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w", encoding="utf-8") as out:
        json.dump(accounts, out, indent=2)
    tmp.replace(args.file)
    print(f"Saved {args.file}. Restart the service to load the new configuration.")


if __name__ == "__main__":
    main()
