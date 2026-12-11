"""Latin words in Russian letters: the Russian Silero voice skips everything it cannot read.

Approximate on purpose: a name said with an accent is better than silence. Claude is also asked to
write names in Russian letters (prompts/ru.mjs); this catches the rest.
"""
import re

# Names that the rules below get wrong.
WORDS = {
    "adguard": "адгард", "ai": "эй-ай", "airbnb": "эйрбиэнби", "amazon": "амазон", "android": "андроид",
    "app": "апп", "apple": "эппл", "assistant": "ассистент", "auto": "авто", "blue": "блю", "bluetooth": "блютус",
    "box": "бокс", "card": "кард", "chat": "чат", "chatgpt": "чат джи-пи-ти", "chrome": "хром", "claude": "клод",
    "cloud": "клауд", "code": "код", "disney": "дисней", "drive": "драйв", "email": "имейл", "facebook": "фейсбук",
    "free": "фри", "gemini": "джемини", "github": "гитхаб", "gmail": "джимейл", "google": "гугл",
    "home": "хоум", "instagram": "инстаграм", "ipad": "айпад", "iphone": "айфон", "lidl": "лидл", "life": "лайф",
    "live": "лайв", "mail": "мейл", "maps": "мэпс", "meta": "мета", "microsoft": "майкрософт", "minecraft": "майнкрафт",
    "music": "мьюзик", "netflix": "нетфликс", "office": "офис", "online": "онлайн", "openai": "оупен эй-ай",
    "pixel": "пиксель", "play": "плей", "premium": "премиум", "pro": "про", "samsung": "самсунг", "siri": "сири",
    "smart": "смарт", "sony": "сони", "spotify": "спотифай", "steam": "стим", "store": "стор", "telegram": "телеграм",
    "the": "зе", "tiktok": "тикток", "tv": "ти-ви", "uber": "убер",
    "waze": "вейз", "web": "веб", "whatsapp": "вотсап", "wifi": "вайфай", "windows": "виндоус",
    "word": "ворд", "you": "ю", "youtube": "ютуб", "zigbee": "зигби", "zoom": "зум",
}
LETTERS = dict(zip("abcdefghijklmnopqrstuvwxyz", (
    "эй би си ди и эф джи эйч ай джей кей эл эм эн о пи кью ар эс ти ю ви дабл-ю икс уай зет").split()))

ENGLISH = [
    ("tion", "шн"), ("sch", "ш"), ("tch", "ч"), ("igh", "ай"), ("sh", "ш"), ("ch", "ч"), ("cz", "ч"), ("sz", "ш"),
    ("th", "т"), ("ph", "ф"), ("wh", "в"), ("ck", "к"), ("qu", "кв"), ("oo", "у"), ("ee", "и"), ("ea", "и"), ("ou", "ау"),
    ("ai", "ей"), ("ay", "ей"), ("ey", "ей"), ("oa", "оу"), ("ow", "оу"), ("aw", "о"), ("ew", "ью"), ("ya", "я"), ("yo", "ё"), ("yu", "ю"),
    ("ce", "се"), ("ci", "си"), ("cy", "си"), ("x", "кс"), ("j", "дж"), ("c", "к"), ("q", "к"), ("w", "в"),
]
POLISH = [
    ("szcz", "щ"), ("dź", "дзь"), ("dż", "дж"), ("ch", "х"), ("cz", "ч"), ("sz", "ш"), ("rz", "ж"), ("ia", "я"), ("ie", "е"), ("ią", "ён"),
    ("ię", "ен"), ("io", "ё"), ("iu", "ю"), ("ją", "ён"), ("ję", "ен"), ("ja", "я"), ("je", "е"), ("jo", "ё"), ("ju", "ю"), ("ał", "ал"), ("ł", "л"),
    ("ą", "он"), ("ę", "эн"), ("ó", "у"), ("ś", "сь"), ("ć", "ць"), ("ń", "нь"), ("ż", "ж"), ("ź", "зь"),
    ("w", "в"), ("c", "ц"), ("j", "й"), ("y", "ы"), ("x", "кс"), ("q", "к"),
]
SINGLE = dict(zip("abdefghiklmnoprstuvyz", "абдефгхиклмнопрстувиз"))
SOFTEN = {"ä": "э", "ö": "ё", "ü": "ю", "ß": "сс", "é": "е", "è": "е", "ê": "е", "ë": "е", "á": "а", "à": "а", "â": "а",
          "í": "и", "î": "и", "ï": "и", "ú": "у", "ù": "у", "û": "у", "ñ": "нь", "ç": "с", "ř": "рж", "š": "ш", "ž": "ж",
          "č": "ч", "ě": "е", "ý": "и", "ů": "у"}
WORD_RE = re.compile(r"[A-Za-zÀ-ÖØ-öø-ž]+")


def spell(word):
    return "-".join(LETTERS[ch] for ch in word.lower())


def replace_all(word, rules):
    """Longest rules come first; letters already replaced are Cyrillic and stay."""
    for latin, russian in rules:
        word = word.replace(latin, russian)
    return "".join(SOFTEN.get(ch) or SINGLE.get(ch, ch) for ch in word)


def say_word(word):
    low = word.lower()
    if low in WORDS:
        return WORDS[low]
    ascii_only = low.isascii()
    # Abbreviations (USB, OBD) and things nobody can pronounce (mqtt) are spelled out.
    if ascii_only and (len(low) == 1 or (word.isupper() and len(low) <= 4) or not re.search("[aeiouy]", low)):
        return spell(low)
    if re.search("[ąćęłńóśźż]", low):
        return replace_all(low, POLISH)
    if low.endswith("s") and low[:-1] in WORDS:
        return WORDS[low[:-1]] + "с"
    # A silent e makes the vowel long: pipe, game, home.
    m = re.fullmatch(r"(.*)([aiou])([bcdfgklmnpstvz])e", low)
    if m and len(low) > 3:
        low = m.group(1) + {"a": "ей", "i": "ай", "o": "оу", "u": "ю"}[m.group(2)] + m.group(3).replace("c", "s")
    if low.startswith("y"):
        low = re.sub("^y(?![aou])", "й", low)
    return replace_all(low, ENGLISH)


def in_russian(text):
    text = re.sub(r"\bwi-fi\b", "вайфай", text, flags=re.I)
    text = re.sub(r"\be-?mail\b", "имейл", text, flags=re.I)
    # CO2, i40: the letters and the number are separate words.
    text = re.sub(r"(?<=[A-Za-z])(?=\d)|(?<=\d)(?=[A-Za-z])", " ", text)
    text = re.sub(r"(?<=[A-Za-z])\.(?=[A-Za-z])", " точка ", text)  # claude.ai
    return WORD_RE.sub(lambda m: say_word(m.group(0)), text)
