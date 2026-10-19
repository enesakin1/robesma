from __future__ import annotations

import asyncio
import socket

from app.loop import loop_factory


def test_loop_factory_returns_selector_loop() -> None:
    loop = loop_factory()
    try:
        assert isinstance(loop, asyncio.SelectorEventLoop)
    finally:
        loop.close()


def test_loop_supports_add_reader() -> None:
    """Regression guard for the Windows ProactorEventLoop failure.

    python-roborock reaches the robot through aiomqtt/paho-mqtt, which registers
    sockets with ``loop.add_reader``/``loop.add_writer``. Windows'
    ProactorEventLoop raises ``NotImplementedError`` for those, which made the
    robot look permanently offline.
    """
    loop = loop_factory()
    reader, writer = socket.socketpair()
    try:
        loop.add_reader(reader.fileno(), lambda: None)
        loop.remove_reader(reader.fileno())
        loop.add_writer(writer.fileno(), lambda: None)
        loop.remove_writer(writer.fileno())
    finally:
        reader.close()
        writer.close()
        loop.close()
