"""Says whether the daily list must be made now (daily-pick.yml): "needed=true" or "needed=false".

The night tries stop when today's list (Turkish date) is already there; a run started by hand and the
midday refresh always go on. Anything unreadable counts as needed.
"""
import datetime
import json
import os

REFRESH = "47 9 * * *"  # the same line as in daily-pick.yml


def needed(event, cron, list_date, now):
    today = (now + datetime.timedelta(hours=3)).strftime("%Y-%m-%d")
    return event != "schedule" or cron == REFRESH or list_date != today


def main():
    try:
        with open("pick.json", encoding="utf-8") as f:
            date = json.load(f).get("date")
    except Exception:
        date = None
    go = needed(os.environ.get("EVENT", ""), os.environ.get("CRON", ""), date, datetime.datetime.now(datetime.timezone.utc))
    print("needed=" + ("true" if go else "false"))


if __name__ == "__main__":
    main()
