"""Import search terms only. Usage: python tools/import_terminal_aliases.py 终端型号别名填写表.xlsx"""
import argparse
import json
import re
import zipfile
from pathlib import Path
from xml.etree import ElementTree as ET

ASSETS = Path(__file__).resolve().parents[1] / "app/src/main/assets"


def require(condition, message):
    if not condition:
        raise ValueError(message)


def workbook(path):
    """Read text cells by column, supporting both Excel shared strings and inline strings."""
    def text(node):
        return "".join(t.text or "" for t in node.findall(".//{*}t"))

    with zipfile.ZipFile(path) as archive:
        def xml(name):
            return ET.fromstring(archive.read(name))
        strings = [text(s) for s in xml("xl/sharedStrings.xml")] if "xl/sharedStrings.xml" in archive.namelist() else []
        paths = {p.get("Id"): p.get("Target") for p in xml("xl/_rels/workbook.xml.rels")}
        for sheet in xml("xl/workbook.xml").findall(".//{*}sheet"):
            name = sheet.get("name")
            if name not in ("终端别名填写", "型号与系统", "模糊匹配"):
                continue
            target = paths[next(v for k, v in sheet.items() if k.endswith("}id"))]
            data = xml(target.lstrip("/") if target.startswith("/") else "xl/" + target)
            rows = []
            for row in data.findall(".//{*}row"):
                cells = {}
                for c in row.findall("{*}c"):
                    col = re.match("[A-Z]+", c.get("r"))[0]
                    value = c.findtext("{*}v", "")
                    if c.get("t") == "s":
                        value = strings[int(value)]
                    if c.get("t") == "inlineStr":
                        value = text(c)
                    if value.strip():
                        cells[col] = value.strip()
                if cells:
                    rows.append(cells)
            require(rows[0]["A"] == "现有终端型号", name)
            yield name, rows


def terms(s):
    return list(dict.fromkeys(v.strip() for v in re.split("[;；]", s or "") if v.strip()))


def models(rows):
    result = {row["A"]: row for row in rows[1:]}
    require(len(result) == len(rows)-1, "重复型号")
    return result


def convert(path):
    sheets = dict(workbook(path))
    editor = sheets["终端别名填写"]
    shortcuts = sheets["模糊匹配"]
    systems = sheets["型号与系统"]
    for tab, prefixes in [(editor, ["已有别名（通用）", "已有别名（仅上海公交）", "新增别名（", "新增别名适用范围"]),
                          (shortcuts, ["厂商搜索词", "型号简写"]), (systems, ["系统名称", "系统代码"])]:
        for col, prefix in zip("BCDE", prefixes):
            require(tab[0][col].startswith(prefix), f"{col} 列应为 {prefix}")
    model_rows, keys = models(editor), models(shortcuts)
    links = {(r["C"], r["A"]) for r in systems[1:]}
    require(keys.keys() == model_rows.keys() == {m for _, m in links}, "三张工作表的型号不一致")
    timeline = json.loads((ASSETS / "trip-terminal-chronology.json").read_text("utf8"))
    catalog = json.loads((ASSETS / "trip-terminal-defaults.json").read_text("utf8"))
    official = {(i, m) for i, sys in catalog.items() for m in sys["choices"]}
    official.update((i, m) for i, sys in timeline.items() for route in sys["routes"].values() for m, *_ in route)
    require(links == official, f"型号与系统关系差异 {len(links ^ official)} 条，请先核对终端数据")
    result = {}
    for model, r in model_rows.items():
        brand = re.match(r"[\u4e00-\u9fff]+", model)[0]
        extra = terms(r.get("D"))
        scopes = terms(r.get("E"))
        common = terms(r.get("B"))
        local = {}
        if r.get("C"):
            local["31010001"] = terms(r["C"])
        if not scopes:
            common.extend(extra)
        for scope in scopes:
            ids = {row["C"] for row in systems[1:] if row["A"] == model and scope in (row["B"], row["C"])}
            require(len(ids) == 1, f"{model} 的适用范围无法唯一确定 {scope}")
            local.setdefault(ids.pop(), []).extend(extra)
        words = keys[model]
        result[model] = dict(brands=list(dict.fromkeys([brand] + terms(words["B"]))),
                             codes=terms(words["C"]), aliases=list(dict.fromkeys(common)), scoped=local)
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("workbook", type=Path)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    data = convert(args.workbook)
    dest = ASSETS / "trip-terminal-search.json"
    payload = "{\n" + ",\n".join("  " + json.dumps(m, ensure_ascii=False) + ": " +
                                json.dumps(data[m], ensure_ascii=False) for m in sorted(data)) + "\n}\n"
    if args.check:
        require(dest.read_text("utf8") == payload, "搜索词与工作簿不同")
    else:
        dest.write_bytes(payload.encode("utf8"))
    print(len(data), "models,", sum(len(row["aliases"]) for row in data.values()), "general aliases")
