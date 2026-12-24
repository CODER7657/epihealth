"""Health advice, copied word for word from official pages.

Nothing here is generated. `python -m epihealth.check_sources` fetches each page and
confirms that every line is still on it.
"""

from typing import Any

CHECKED_ON = "2026-12-25"

ADVICE: dict[str, dict[str, Any]] = {
    "heat": {
        "items": [
            "Drink sufficient water whenever possible, even if you are not thirsty.",
            "Use Oral Rehydration Solution (ORS), and consume homemade drinks like lemon water, "
            "butter milk/lassi, fruit juices with some added salt.",
            "Eat seasonal fruits and vegetables with high water content like water melon, "
            "musk melon, orange, grapes, pineapple, cucumber, lettuce or other locally "
            "available fruits and vegetables.",
            "Wear thin loose, cotton garments preferably light coloured",
            "If going outdoor, limit your outdoor activity to cooler times of the day "
            "i.e., morning and evening",
        ],
        "source": {
            "name": "Ministry of Health and Family Welfare, India: Heatwave advisory 2026",
            "url": "https://ncdc.mohfw.gov.in/uploads/pdf/"
            "5.%20Public%20Health%20Advisory_Extreme%20HeatHeatwave.pdf",
            "checked_on": CHECKED_ON,
        },
    },
    "air": {
        "items": [
            "Limit outdoor activity during high AQI periods, especially strenuous exercise.",
            "Protect children, elderly individuals, and people with respiratory or "
            "cardiovascular diseases.",
        ],
        "source": {
            "name": "Central Pollution Control Board, India: About National AQI",
            "url": "https://app.cpcbccr.com/ccr_docs/About_AQI.pdf",
            "checked_on": CHECKED_ON,
        },
    },
    "uv": {
        "items": [
            "Limit time in the midday sun.",
            "Seek shade.",
            "Wear a broad brimmed hat to protect the eyes, face, ears and neck.",
        ],
        "source": {
            "name": "World Health Organization: Ultraviolet radiation",
            "url": "https://www.who.int/news-room/fact-sheets/detail/ultraviolet-radiation",
            "checked_on": CHECKED_ON,
        },
    },
    "mosquito": {
        "items": [
            "clothes that cover as much of your body as possible",
            "mosquito nets, ideally sprayed with insect repellent, if sleeping during the day",
            "window screens",
            "mosquito repellents (containing DEET, Picaridin or IR3535)",
        ],
        "intro": "To lower your risk of getting dengue, protect yourself from mosquito bites "
        "by using:",
        "source": {
            "name": "World Health Organization: Dengue",
            "url": "https://www.who.int/news-room/fact-sheets/detail/dengue-and-severe-dengue",
            "checked_on": CHECKED_ON,
        },
    },
}
HAZARDS = tuple(ADVICE)
