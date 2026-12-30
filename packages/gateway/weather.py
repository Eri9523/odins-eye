"""Whether it is raining somewhere, from Open-Meteo. The phone only talks to this server, so it asks here."""

import json
import urllib.request

URL = "https://api.open-meteo.com/v1/forecast?latitude={:.1f}&longitude={:.1f}&current=weather_code,is_day"
RAIN = {*range(51, 68), *range(80, 83)}  # WMO codes, with drizzle and showers.
STORM = range(95, 100)


def is_place(body):
    latitude, longitude = body.get("latitude"), body.get("longitude")
    are_numbers = all(type(value) in (int, float) for value in (latitude, longitude))
    return are_numbers and abs(latitude) <= 90 and abs(longitude) <= 180


def weather(latitude, longitude):
    """`sky` is None when neither rain nor a storm. Rounded, the place is some 10 km wide."""
    with urllib.request.urlopen(URL.format(latitude, longitude), timeout=8) as response:
        now = json.load(response)["current"]
    code = now["weather_code"]
    return {"sky": "storm" if code in STORM else "rain" if code in RAIN else None, "isDay": now["is_day"] == 1}
