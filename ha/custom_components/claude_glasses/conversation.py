"""The "Claude" Assist agent: question → glasses server → answer.

If the phrase ends with "выведи на Nest / на колонку" (say it on the speaker), the answer is spoken by
the Eugene voice on the speaker (NEST_PLAYER), and the phone only confirms briefly.
"""

from __future__ import annotations

import logging
import re

from homeassistant.components import conversation
from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant
from homeassistant.helpers import intent
from homeassistant.helpers.entity_platform import AddEntitiesCallback

from . import async_post
from .const import DOMAIN, NEST_PLAYER

_LOGGER = logging.getLogger(__name__)

_CMD = (
    r"(?:выведи|выводи|скажи|озвучь|расскажи|включи|отправь|передай)\s+"
    r"(?:это\s+|ответ\s+)?(?:на|в|через)\s+"
    r"(?:(?:google|гугл\w*)\s+)?(?:нест\w*|nest\w*|нэст\w*|колонк\w*|салон\w*|google|гугл\w*)"
    r"(?:\s+(?:мини|mini|два|2|ту))*"
)
# The command at the end of the phrase ("…, выведи на Nest") or at the start ("Выведи на колонку: …").
TO_NEST = re.compile(
    rf"[\s,.;:—-]*\b{_CMD}[\s.!?]*$|^\s*{_CMD}[\s,.;:—-]*", re.IGNORECASE
)


async def async_setup_entry(
    hass: HomeAssistant, entry: ConfigEntry, async_add_entities: AddEntitiesCallback
) -> None:
    async_add_entities([ClaudeAgent(entry)])


class ClaudeAgent(conversation.ConversationEntity):
    _attr_has_entity_name = True
    _attr_name = "Claude"

    def __init__(self, entry: ConfigEntry) -> None:
        self._attr_unique_id = f"{entry.entry_id}_conversation"

    @property
    def supported_languages(self):
        return "*"

    async def async_process(
        self, user_input: conversation.ConversationInput
    ) -> conversation.ConversationResult:
        text = user_input.text.strip()
        to_nest = bool(TO_NEST.search(text))
        if to_nest:
            text = TO_NEST.sub("", text).strip() or "Коротко статус по дому."
        try:
            r = await async_post(self.hass, "/ask", {"text": text}, timeout=95)
            r.raise_for_status()
            data = await r.json()
            answer = (data.get("answer") or "").strip()
            if data.get("need_camera"):
                answer = "Тут нужна камера — спроси через очки."
        except Exception as err:  # noqa: BLE001
            _LOGGER.warning("ai-glasses server: %s", err)
            answer = "Сервер Claude не отвечает."
            to_nest = False

        speech = answer or "Нечего сказать."
        if to_nest and answer:
            await self.hass.services.async_call(
                "tts",
                "speak",
                {
                    "entity_id": f"tts.{DOMAIN}_eugene",
                    "media_player_entity_id": NEST_PLAYER,
                    "message": answer,
                    "cache": False,
                },
                blocking=False,
            )
            speech = "Говорю на колонке."

        response = intent.IntentResponse(language=user_input.language)
        response.async_set_speech(speech)
        return conversation.ConversationResult(
            response=response,
            conversation_id=user_input.conversation_id,
            continue_conversation=not to_nest and answer.endswith("?"),
        )
