"""拉公开历史接口，生成单测用的真实开奖数据（最近两年，接口原样）。

用法：python3 tools/参照/fetch_history.py
输出：app/src/test/resources/draws/xinao.csv、aomen.csv，表头 expect,openTime,openCode,zodiac。
只去掉完全相同的重复行（相邻年份接口有重叠）；同一期号内容不同的行都保留，留给清洗代码报「冲突」。
"""
import csv
import datetime
import json
import os
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT = os.path.join(ROOT, "app", "src", "test", "resources", "draws")
KEYS = {"macaujc2": "xinao.csv", "macaujc": "aomen.csv"}


def fetch(key, year):
    url = f"https://history.macaumarksix.com/history/{key}/y/{year}"
    req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
    with urllib.request.urlopen(req, timeout=60) as r:
        body = json.load(r)
    return body.get("data") or []


def main():
    this_year = datetime.date.today().year
    for key, name in KEYS.items():
        rows, seen = [], set()
        for year in (this_year - 2, this_year - 1, this_year):
            for r in fetch(key, year):
                row = (r.get("expect", ""), r.get("openTime", ""), r.get("openCode", ""), r.get("zodiac", ""))
                if row in seen:
                    continue
                seen.add(row)
                rows.append(row)
        last = max(datetime.date.fromisoformat(r[1][:10]) for r in rows)
        start = last.replace(year=last.year - 2)  # 最新一期往前两年（不含当天）
        kept = [r for r in rows if datetime.date.fromisoformat(r[1][:10]) > start]
        with open(os.path.join(OUT, name), "w", newline="", encoding="utf-8") as f:
            w = csv.writer(f, quoting=csv.QUOTE_ALL)
            w.writerow(["expect", "openTime", "openCode", "zodiac"])
            w.writerows(kept)
        issues = sorted(r[0] for r in kept)
        print(f"{name}: {len(kept)} 行，{issues[0]} ～ {issues[-1]}，日期 {start + datetime.timedelta(days=1)} ～ {last}")


if __name__ == "__main__":
    main()
