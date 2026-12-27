#!/usr/bin/env python3
"""Import 系统总表's ordered, distinct results. Requires openpyxl."""
import argparse
import json
from pathlib import Path

import openpyxl

def load_defaults(path):
    book = openpyxl.load_workbook(path, read_only=True, data_only=True)
    try:
        sheet = book["系统总表"]
        rows = sheet.iter_rows(min_row=6, min_col=4, max_col=7, values_only=True)
        if next(rows) != ("收单系统", "异地卡分组", "使用结果", "结果类别"):
            raise ValueError("系统总表 columns D–G do not match the expected headers")
        names = {"澳门巴士": "澳門巴士"}
        systems = {}
        for system, _, result, category in rows:
            if category not in {"实测票价", "环节验证"}:
                continue
            if not isinstance(system, str) or not system.strip() or not isinstance(result, str) or not result.strip():
                raise ValueError("Missing system or result in a usable row")
            system = names.get(system.strip(), system.strip())
            values = systems.setdefault(system, {})
            values.setdefault(result.strip(), None)
        return {system: list(values) for system, values in systems.items()}
    finally:
        book.close()

def main():
    p = argparse.ArgumentParser()
    p.add_argument("workbook", type=Path)
    p.add_argument("output", type=Path)
    args = p.parse_args()
    data = load_defaults(args.workbook)
    args.output.write_text(json.dumps(data, ensure_ascii=False, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"{len(data)} systems, {sum(len(values) for values in data.values())} system–result pairs")

if __name__ == "__main__":
    main()
