"""Eugene TTS: Silero v5.3 on the glasses server (local, no limits)."""

from __future__ import annotations

from homeassistant.components.tts import TextToSpeechEntity
from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant
from homeassistant.helpers.entity_platform import AddEntitiesCallback

from . import async_post
from .const import DEFAULT_VOICE


async def async_setup_entry(
    hass: HomeAssistant, entry: ConfigEntry, async_add_entities: AddEntitiesCallback
) -> None:
    async_add_entities([EugeneTts(entry)])


class EugeneTts(TextToSpeechEntity):
    _attr_name = "Claude Glasses Eugene"
    _attr_default_language = "ru"
    _attr_supported_languages = ["ru"]
    _attr_supported_options = ["voice"]

    def __init__(self, entry: ConfigEntry) -> None:
        self._attr_unique_id = f"{entry.entry_id}_tts_eugene"

    async def async_get_tts_audio(self, message, language, options):
        voice = (options or {}).get("voice") or DEFAULT_VOICE
        r = await async_post(self.hass, "/tts", {"text": message, "voice": voice}, timeout=60)
        if r.status != 200:
            return None, None
        return "wav", await r.read()
