"""Claude Glasses constants: how Home Assistant reaches the glasses server (HA_BRIDGE=1 in server/.env).

Put your own values into local.py next to this file; git ignores it.
"""

DOMAIN = "claude_glasses"
BASE_URL = "http://127.0.0.1:8790"
# The glasses server generates the token; it never gets into the HA config.
TOKEN_FILE = "/share/byo-ai-glasses/server/.ha-token"
DEFAULT_VOICE = "eugene"
# The speaker for "выведи на Nest" (say it on the Nest).
NEST_PLAYER = "media_player.speaker"

try:
    from .local import *  # noqa: F403
except ImportError:
    pass
