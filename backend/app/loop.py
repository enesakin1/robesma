"""Event loop used when the server is started.

python-roborock keeps a persistent MQTT connection to the robot through
aiomqtt/paho-mqtt. Those libraries register socket callbacks with
``loop.add_reader`` / ``loop.add_writer``.

On Windows uvicorn's default loop is ``ProactorEventLoop``, which does not
implement those methods at all; every device connection then dies with
``NotImplementedError`` and the robot looks permanently offline. The selector
loop avoids that on every platform.

Selected through uvicorn's ``--loop`` option as ``app.loop:loop_factory``.
In uvicorn 0.54.0 a *custom* ``--loop`` target is handed straight to
``asyncio.run(..., loop_factory=...)``, so it must take no arguments and return
a ready-to-use loop instance (unlike the built-in names, which return classes).
Verified against uvicorn 0.54.0.
"""

from __future__ import annotations

import asyncio


def loop_factory() -> asyncio.AbstractEventLoop:
    """Create the event loop uvicorn must run on: selector, never proactor."""
    return asyncio.SelectorEventLoop()
