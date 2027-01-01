"""Creates an access token for one phone. The token is shown once; only its hash goes to the server.

    python -m tools.new_device_token my-android 2027-12-31
"""
import hashlib
import json
import re
import secrets
import sys
from datetime import date


def main() -> None:
    if len(sys.argv) != 3 or not re.fullmatch(r"[a-z0-9-]{1,40}", sys.argv[1]):
        raise SystemExit("Usage: python -m tools.new_device_token <device-name: a-z, 0-9, -> <expiry: YYYY-MM-DD>")
    expires = date.fromisoformat(sys.argv[2]).isoformat()
    token = secrets.token_urlsafe(32)
    entry = {"id": sys.argv[1], "sha256": hashlib.sha256(token.encode()).hexdigest(), "scopes": ["ai", "usage"], "expires": expires}
    print("Enter this in the app on that phone. It can't be shown again:\n\n  " + token)
    print('\nAdd this to "devices" in the ai-device-tokens secret:\n\n  ' + json.dumps(entry))


if __name__ == "__main__":
    main()
