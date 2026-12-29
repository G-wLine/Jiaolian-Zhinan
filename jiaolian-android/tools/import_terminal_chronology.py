#!/usr/bin/env python3
"""Read saved HTML JSON and verify counts and combine observed dates into model periods."""
import collections
import datetime as dt
import json
import re
import sys
import unicodedata
from pathlib import Path
import openpyxl

def key(s):
    return re.sub(r"\s+", "", unicodedata.normalize("NFKC", s)).lower()

def code(day):
    return int(day.strftime("%Y%m%d"))

assets = Path(__file__).resolve().parents[1] / "app/src/main/assets"
old = json.loads((assets / "trip-terminal-defaults.json").read_text())
original = {(i,key(route),key(model)):(model, end, count)
            for i, system in old.items() for route, rows in system["routes"].items()
            for model, end, count in rows}
book = openpyxl.load_workbook(sys.argv[2], read_only=True, data_only=True)
official = {}
for row in book["线路型号"].values:
    if len(row) < 13 or not str(row[12]).isdigit():
        continue
    _,_,_,_,route,model,count,_,_,first,last,_,system,*_ = row
    k = (str(system),key(route),key(model))
    assert k not in official
    official[k] = (route,model,count,code(first),code(last))
book.close()
html = Path(sys.argv[1]).read_text()
systems, records = json.JSONDecoder().raw_decode(html.split("const [systems,data]=",1)[1].lstrip())[0]
names = {row[19]:row[2] for row in systems}
actual = collections.defaultdict(dict)
for i, rows in records.items():
    for e in rows:
        if not (e[1] and e[4] and e[5]):
            continue
        d = code(dt.date.fromisoformat(e[5]))
        k = (i,key(e[4]),key(e[1]))
        prior = actual[k].setdefault(e[8],d)
        assert prior == d
assert actual.keys() == official.keys()
assert original.keys() <= official.keys()
places = json.loads((assets / "trip-tunionfans-places.json").read_text())
# Close a period when a different model is observed. Shared days stay
# individual in each model, so they cannot silently extend a period.
def periods_for(models_by_day):
    periods = collections.defaultdict(list)
    active = None
    for day, models in sorted(models_by_day.items()):
        if len(models) == 1:
            model = next(iter(models))
            if active == model:
                periods[model][-1][1] = day
            else:
                periods[model].append([day, day])
            active = model
        else:
            active = None
            for model in models:
                periods[model].append([day, day])
    return periods


samples_by_place = collections.defaultdict(lambda: collections.defaultdict(set))
for (system, place, model), records_by_id in actual.items():
    for day in records_by_id.values():
        samples_by_place[system, place][day].add(model)
periods = {place: periods_for(observations) for place, observations in samples_by_place.items()}
out = {}
for (i,place_norm,model_norm), (place,model,count,first,last) in sorted(official.items()):
    k=i,place_norm,model_norm
    days=sorted(set(actual[k].values()))
    assert days[0]==first and days[-1]==last and len(actual[k])==count, (k,count,len(actual[k]))
    model=original.get(k,(model,))[0]
    s=out.setdefault(i,{"city":places.get(i,{}).get("city",old.get(i,{}).get("city",i[:4])),"name":old.get(i,{}).get("name",names[i]),"routes":{}})
    spans = periods[i, place_norm][model_norm]
    assert spans[0][0] == first and spans[-1][1] == last
    s["routes"].setdefault(place_norm,[]).append([model,[a if a == b else [a,b] for a,b in spans],count])
new=official.keys()-original.keys()
multi=disjoint=0
for s in out.values():
    for entries in s["routes"].values():
        if len(entries)<2:
            continue
        multi+=1
        def bounds(entry):
            first, last = entry[1][0], entry[1][-1]
            return first if isinstance(first,int) else first[0], last if isinstance(last,int) else last[1]
        ordered=sorted(map(bounds,entries))
        disjoint+=all(a[1]<b[0] for a,b in zip(ordered,ordered[1:]))
print(f"old={len(original)} all={len(official)} new={len(new)} newSystemsAffected={len({k[0] for k in new})} "
      f"newPlaces={len({k[:2] for k in new}-{k[:2] for k in original})} observations={sum(map(len,actual.values()))} "
      f"periods={sum(len(p) for per_place in periods.values() for p in per_place.values())} multi={multi} disjoint={disjoint} overlapping={multi-disjoint}")
(assets/"trip-terminal-chronology.json").write_text(json.dumps(out,ensure_ascii=False,separators=(",",":"))+"\n")
