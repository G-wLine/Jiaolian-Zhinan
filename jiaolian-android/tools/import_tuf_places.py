#!/usr/bin/env python3
"""Import candidate names from the approved 线路覆盖 sheet (requires openpyxl)."""
import argparse
import json
import re
from pathlib import Path

from openpyxl import load_workbook


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("workbook", type=Path)
    parser.add_argument("--output", type=Path, help="write to a separate preview path")
    parser.add_argument("--existing", type=Path,
                        help="tab-separated exact system/name overlaps emitted by ExistingTufPlaces")
    args = parser.parse_args()
    assets = Path(__file__).resolve().parents[1] / "app/src/main/assets"
    _, catalog = json.loads((assets / "trip-tunionfans-choices.json").read_text(encoding="utf-8"))
    cities = {}
    for city, names in catalog.items():
        for name in names:
            cities.setdefault(name, set()).add(city)

    # Imported system ID -> exact app catalog spelling and catalog city.
    aliases = {"82000001": ("澳門巴士", "8200")}
    workbook = load_workbook(args.workbook, read_only=True, data_only=True)
    cells = iter(workbook["线路覆盖"].iter_rows(min_row=6, values_only=True))
    header = next(cells)
    i_id, i_system, i_place = map(header.index, ("系统编号", "系统", "线路或站点"))
    result = {}
    count = 0
    for row in cells:
        if row[i_id] is None:
            if row[i_system] is not None or row[i_place] is not None:
                raise ValueError(f"Missing system ID: {row}")
            continue
        system_id, system, place = (str(row[i]).strip() if row[i] is not None else ""
                                    for i in (i_id, i_system, i_place))
        if not re.fullmatch(r"[0-9]{8}", system_id) or not system or not place:
            raise ValueError(f"Invalid candidate row: {row}")
        if system_id in aliases:
            name, city = aliases[system_id]
        else:
            name = system
            matches = cities.get(name, set())
            if system_id[:4] in matches:
                city = system_id[:4]
            elif len(matches) == 1 and system_id.startswith("50") and "5001" in matches:
                # District-system IDs are cataloged under Chongqing municipality.
                city = "5001"
            else:
                raise ValueError(f"System {system_id} / {name} not unambiguously in app catalog: {matches}")
        if name not in catalog[city]:
            raise ValueError(f"System {system_id} / {name} is not offered in {city}")
        group = result.setdefault(system_id, {"city": city, "system": name, "places": {}})
        if (group["city"], group["system"]) != (city, name):
            raise ValueError(f"Conflicting catalog labels for {system_id}")
        if place not in group["places"]:
            group["places"][place] = None
            count += 1
    workbook.close()
    identities = set()
    lines = []
    existing = ({tuple(line.split("\t", maxsplit=1)) for line in
                 args.existing.read_text(encoding="utf-8").splitlines()} if args.existing else set())
    overlaps = 0
    for system_id, group in sorted(result.items()):
        identity = (group["city"], group["system"])
        if identity in identities:
            raise ValueError(f"More than one system ID for app catalog identity {identity}")
        identities.add(identity)
        overlaps += sum((system_id, place) in existing for place in group["places"])
        group["places"] = [place for place in group["places"] if (system_id, place) not in existing]
        lines.append(json.dumps(system_id) + ":" + json.dumps(group, ensure_ascii=False, separators=(",", ":")))
    (args.output or assets / "trip-tunionfans-places.json").write_text("{\n" + ",\n".join(lines) + "\n}\n", encoding="utf-8")
    print(f"{count} source names across {len(result)} system IDs; {overlaps} existing; {count - overlaps} imported")


if __name__ == "__main__":
    main()
