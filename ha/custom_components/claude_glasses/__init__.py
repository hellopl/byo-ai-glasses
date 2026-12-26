"""Claude Glasses: the same Claude as in the glasses as an Assist agent, and the Eugene voice as TTS."""

from __future__ import annotations

from pathlib import Path

import aiohttp

from homeassistant.config_entries import ConfigEntry
from homeassistant.const import Platform
from homeassistant.core import HomeAssistant
from homeassistant.helpers.aiohttp_client import async_get_clientsession

from .const import BASE_URL, TOKEN_FILE

PLATFORMS = [Platform.CONVERSATION, Platform.TTS]


async def async_setup_entry(hass: HomeAssistant, entry: ConfigEntry) -> bool:
    await hass.config_entries.async_forward_entry_setups(entry, PLATFORMS)
    return True


async def async_unload_entry(hass: HomeAssistant, entry: ConfigEntry) -> bool:
    return await hass.config_entries.async_unload_platforms(entry, PLATFORMS)


async def async_post(hass: HomeAssistant, path: str, body: dict, timeout: int):
    """POST to the glasses server; the token is read from the file on every call."""
    token = (await hass.async_add_executor_job(Path(TOKEN_FILE).read_text)).strip()
    session = async_get_clientsession(hass)
    return await session.post(
        BASE_URL + path,
        json=body,
        headers={"Authorization": f"Bearer {token}"},
        timeout=aiohttp.ClientTimeout(total=timeout),
    )
