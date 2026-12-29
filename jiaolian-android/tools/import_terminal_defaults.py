#!/usr/bin/env python3
"""Build the terminal suggestion catalog from the five named workbook sheets."""
import argparse
from collections import defaultdict
import json
from pathlib import Path
import re

from openpyxl import load_workbook


def sheet(workbook, name, required):
    rows = iter(workbook[name].values)
    for row in rows:
        if all(x in row for x in required):
            headers = row
            break
    else:
        raise ValueError(f"{name}: missing headers {required}")
    for row in rows:
        entry = dict(zip(headers, row))
        if entry.get("系统编号"):
            yield entry


def system_id(row):
    value = str(row["系统编号"]).strip()
    if not re.fullmatch(r"[0-9]{8}", value):
        raise ValueError(f"Invalid system ID: {value}")
    return value


def text(value):
    return str(value or "").strip()


def ordinal(value):
    return int(value.strftime("%Y%m%d")) if value else 0


def build(workbook):
    identity = ("系统编号", "系统", "受理城市")
    result = {}
    for row in sheet(workbook, "系统目录", identity):
        code = system_id(row)
        if code in result:
            raise ValueError(f"Duplicate ID: {code}")
        result[code] = {"city":("5001" if code.startswith("5002") else code[:4]), "name":text(row["系统"]), "top":"", "choices":[], "routes":{}}
    outside = {system_id(x) for x in sheet(workbook, "范围外系统", identity)}
    if outside.intersection(result):
        raise ValueError("System also listed outside scope")
    main, supplement = defaultdict(list), defaultdict(list)

    def checked_id(row):
        code = system_id(row)
        if code not in result or result[code]["name"] != text(row["系统"]):
            raise ValueError(f"Unmatched workbook row: {code}, {row.get('系统')}")
        return code

    for name,bucket in [("终端频次",main),("含补查频次",supplement)]:
        for row in sheet(workbook,name,(*identity,"排名","厂商专名及型号")):
            model = text(row["厂商专名及型号"])
            if model:
                bucket[checked_id(row)].append((int(row["排名"]),model,row))
    for code, record in result.items():
        m=sorted(main[code],key=lambda a:a[0])
        s=sorted(supplement[code],key=lambda a:a[0])
        record["choices"]=list(dict.fromkeys(a[1] for a in m+s))
        m1,s1=[[a for a in seq if a[0]==1] for seq in (m,s)]
        if len(m1)==len(s1)==1 and m1[0][1]==s1[0][1]:
            row=m1[0][2]
            if int(row["次数"])>=3 and int(row["线路站点"])>=2:
                record["top"]=m1[0][1]
    for row in sheet(workbook,"线路型号",(*identity,"线路或站点","厂商专名及型号","最近测试","总次数")):
        code=checked_id(row)
        route,model=text(row["线路或站点"]),text(row["厂商专名及型号"])
        if route and model:
            result[code]["routes"].setdefault(route,[]).append([model,ordinal(row["最近测试"]),int(row["总次数"])])
    return result


if __name__ == "__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("workbook",type=Path)
    parser.add_argument("output",type=Path)
    args=parser.parse_args()
    ws=load_workbook(args.workbook,read_only=True,data_only=True)
    result=build(ws)
    args.output.write_text(json.dumps(result,ensure_ascii=False,separators=(",",":"))+"\n",encoding="utf-8")
    print(f"systems={len(result)} eligible_system_default={sum(bool(r['top']) for r in result.values())} "
          f"systems_with_candidates={sum(bool(r['choices']) for r in result.values())} "
          f"route_observations={sum(len(a) for r in result.values() for a in r['routes'].values())}")
