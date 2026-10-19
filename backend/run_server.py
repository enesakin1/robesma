"""Run the Roboesma backend locally.

Why this file exists instead of a plain ``uvicorn`` command:

python-roborock talks to the robot over MQTT with aiomqtt/paho-mqtt, which uses
``loop.add_reader``/``loop.add_writer``. On Windows the event loop uvicorn picks
by default (``ProactorEventLoop``) does not implement them, so the robot
connection always fails. This launcher forces the selector loop
(``app/loop.py``), which works on Windows, Linux and in Docker alike.

Usage (from the ``backend`` folder):

    .\\.venv\\Scripts\\python.exe run_server.py

Environment: HOST, PORT, TRUST_PROXY (only set TRUST_PROXY behind a real proxy).
All other settings come from ``.env`` / the environment, see ``app/config.py``.
"""

from __future__ import annotations

import os

import uvicorn

from app.main import create_app


def _env_flag(name: str) -> bool:
    return os.getenv(name, "").strip().lower() in {"1", "true", "yes", "on"}


def main() -> None:
    trust_proxy = _env_flag("TRUST_PROXY")
    uvicorn.run(
        create_app(),
        host=os.getenv("HOST", "0.0.0.0"),
        port=int(os.getenv("PORT", "8080")),
        loop="app.loop:loop_factory",
        # X-Forwarded-* is only trusted when a real reverse proxy is in front,
        # otherwise a client could spoof its own address for rate limiting.
        proxy_headers=trust_proxy,
        forwarded_allow_ips="*" if trust_proxy else None,
    )


if __name__ == "__main__":
    main()
