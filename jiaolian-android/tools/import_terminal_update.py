"""Merge the refreshed national route and terminal tables without counting their shared evidence twice."""
import argparse
import collections as C
import datetime as dt
import json
import re
import subprocess
import sys
import tempfile
import unicodedata
from pathlib import Path

from openpyxl import load_workbook


def norm(s):
    return re.sub(r"\s+", "", unicodedata.normalize("NFKC", str(s))).lower()


def rows(workbook, sheet):
    it = workbook[sheet].iter_rows(min_row=6, values_only=True)
    head = next(it)
    return [dict(zip(head, row)) for row in it if row[1] is not None]


def day(value):
    assert isinstance(value, (dt.date, dt.datetime)), value
    return value.year * 10000 + value.month * 100 + value.day


def bounds(value):
    return (value, value) if isinstance(value, int) else tuple(value)


def main():
    args = argparse.ArgumentParser(description=__doc__)
    for name in ("updated", "timeline", "previous", "previous_html", "output"):
        args.add_argument(name, type=Path)
    a = args.parse_args()
    tools = Path(__file__).resolve().parent
    assets = tools.parent / "app/src/main/assets"
    a.output.mkdir(parents=True, exist_ok=True)
    books = [load_workbook(p, read_only=True, data_only=True) for p in (a.updated, a.timeline, a.previous)]
    updated, timeline, previous = books
    def load(name):
        return json.loads((assets / name).read_text(encoding="utf-8"))
    def save(name, value):
        (a.output / name).write_text(json.dumps(value, ensure_ascii=False, separators=(",", ":"))+"\n", encoding="utf-8")
    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / "places.json"
        subprocess.run([sys.executable, str(tools / "import_tuf_places.py"), str(a.updated), "--output", str(path)], check=True)
        all_places = json.loads(path.read_text())
    old_places = load("trip-tunionfans-places.json")
    baseline_places = {(str(r["系统编号"]), str(r["线路或站点"])) for r in rows(previous, "线路覆盖")}
    new_places = {(str(r["系统编号"]), str(r["线路或站点"])) for r in rows(updated, "新增线路站点")}
    assert new_places == {(i, p) for i, d in all_places.items() for p in d["places"]} - baseline_places
    existing = {(i, norm(p)) for i, d in old_places.items() for p in d["places"]}
    added_places = 0
    for i, info in all_places.items():
        target = old_places.setdefault(i, dict(info, places=[]))
        assert (target["city"],target["system"]) == (info["city"],info["system"])
        for place in info["places"]:
            k = i, norm(place)
            if (i, place) in new_places and k not in existing:
                target["places"].append(place)
                existing.add(k)
                added_places += 1

    def model_sources(book):
        by_raw = C.defaultdict(set)
        for r in rows(book, "厂商与型号"):
            by_raw[norm(r["原厂商"]), norm(r["原型号"])].add(str(r["厂商专名及型号"]))
        return by_raw
    before, after = model_sources(previous), model_sources(updated)
    successor = C.defaultdict(set)
    for raw in before.keys() & after.keys():
        for m in before[raw]:
            successor[norm(m)].update(after[raw])
    rename = {k: next(iter(v)) for k, v in successor.items()
              if len(v) == 1 and norm(next(iter(v))) != k}
    def canonical(m):
        return rename.get(norm(m), m)
    old = load("trip-terminal-chronology.json")
    old_display = {}
    base = {}
    for i, s in old.items():
        for route, vals in s["routes"].items():
            for model, spans, count in vals:
                display = canonical(model)
                k = i, norm(route), norm(display)
                assert k not in base
                base[k] = (display, spans, count)
                if display != model:
                    old_display[model] = display
    old_html = a.previous_html.read_text(encoding="utf-8")
    _, source = json.JSONDecoder().raw_decode(old_html.split("const [systems,data]=",1)[1].lstrip())[0]
    earlier_days = C.defaultdict(set)
    for i, records in source.items():
        for r in records:
            if r[1] and r[4] and r[5]:
                earlier_days[i,norm(r[4]),norm(canonical(r[1]))].add(day(dt.date.fromisoformat(r[5])))

    newer = {}
    observed = C.defaultdict(set)
    external = []
    for r in rows(updated, "线路型号"):
        i, route, model = str(r["系统编号"]), str(r["线路或站点"]), str(r["厂商专名及型号"])
        k = i,norm(route),norm(model)
        first, last, count = day(r["最早测试"]), day(r["最近测试"]), r["总次数"]
        assert k not in newer and first <= last and isinstance(count,int) and count>0
        if r["外供设备"]:
            external.append(k)
            continue
        newer[k] = (model, first, last, count)
        observed[k].update((first,last))

    def local_same_day(book):
        seen = set()
        for r in rows(book, "同线型号对照"):
            if r["最近同日"] is None:
                continue
            i, route = str(r["系统编号"]), norm(r["线路或站点"])
            for col in ("型号甲","型号乙"):
                k = i,route,norm(canonical(r[col]))
                if k in newer:
                    seen.add((k,day(r["最近同日"])))
        return seen
    first_sheet, second_sheet = local_same_day(updated), local_same_day(timeline)
    assert first_sheet == second_sheet, (first_sheet-second_sheet,second_sheet-first_sheet)
    for k, d in second_sheet:
        model, first, last, _ = newer[k]
        assert first <= d <= last
        observed[k].add(d)

    all_dates = C.defaultdict(lambda: C.defaultdict(set))
    for k, dates in observed.items():
        for d in dates:
            all_dates[k[:2]][d].add(k[2])
    assert not (base.keys() - (newer.keys() | set(external)))
    result = {i:dict(s,routes={}) for i,s in old.items()}
    broken_spans = 0
    for k in sorted(base.keys() | newer.keys()):
        i, route, model_key = k
        if k in external:
            # Preserve any previously accepted evidence, but never add the external samples to local ranking.
            model, spans, count = base[k]
        else:
            model, first, last, count = newer[k]
            covered = set()
            kept = []
            if k in base:
                old_model, old_spans, old_count = base[k]
                model = old_model
                assert count >= old_count
                for span in old_spans:
                    lo, hi = bounds(span)
                    assert first <= lo <= hi <= last
                    competing = any(lo < d < hi and names - {model_key} for d,names in all_dates[k[:2]].items())
                    if competing:
                        broken_spans += 1
                        dates = {d for d in earlier_days[k] if lo <= d <= hi}
                        kept.extend(dates|{lo,hi})
                    else:
                        kept.append(span)
                    covered.update(d for d in observed[k] if lo <= d <= hi and not competing)
            spans = sorted(set(v for v in kept if isinstance(v,int)) | (observed[k]-covered))
            spans.extend(v for v in kept if not isinstance(v,int))
            spans.sort(key=bounds)
        if i not in result:
            info = all_places[i]
            result[i] = {"city":info["city"],"name":info["system"],"routes":{}}
        result[i]["routes"].setdefault(route, []).append([model,spans,count])

    defaults = load("trip-terminal-defaults.json")
    for s in defaults.values():
        s["top"] = canonical(s["top"])
        s["choices"] = list(dict.fromkeys(map(canonical,s["choices"])))
        for rs in s["routes"].values():
            for r in rs:
                r[0] = canonical(r[0])
    alias_asset = "trip-terminal-model-aliases.json"
    all_aliases = load(alias_asset) if (assets / alias_asset).exists() else {}
    all_aliases.update({m:orig for orig,m in old_display.items()})
    save("trip-terminal-model-aliases.json", all_aliases)
    save("trip-terminal-defaults.json", defaults)
    save("trip-terminal-chronology.json", result)
    # Restore the existing line-oriented asset format for reviewable diffs.
    (a.output / "trip-tunionfans-places.json").write_text("{\n"+",\n".join(
        json.dumps(i)+":"+json.dumps(d,ensure_ascii=False,separators=(",",":")) for i,d in sorted(old_places.items()))+"\n}\n",encoding="utf-8")
    print(f"routes_added={added_places}; route_model_old={len(base)} new={len(newer)} added={len(newer.keys()-base.keys())}; "
          f"renamed={len(old_display)}; same_day_evidence_points={len(second_sheet)}; external_rows={len(external)}; "
          f"prior_intervals_split={broken_spans}; systems={len(result)}; samples={sum(r[2] for d in result.values() for group in d['routes'].values() for r in group)}")
    for book in books:
        book.close()

if __name__ == "__main__":
    main()
