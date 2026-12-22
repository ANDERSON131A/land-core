"""Validate planning fixtures and links. No implementation under test."""
from pathlib import Path
import json
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
EX = ROOT / "examples"


def require(ok, message):
    if not ok:
        raise ValueError(message)


def unique(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, f"duplicate key: {key}")
        result[key] = value
    return result


def data(name):
    return json.loads((EX / name).read_text(encoding="utf-8"), object_pairs_hook=unique)


def policy(name):
    # Deliberately limited to the checked-in scalar examples. Not a YAML loader.
    rows = (EX / "policies" / (name + ".yml")).read_text(encoding="utf-8").splitlines()
    fields = []
    section = ""
    for row in rows:
        match = re.fullmatch(r"(  )?([a-z_]+):(?: ([A-Za-z0-9_-]+))?", row)
        require(match, f"unsupported policy example line: {row}")
        indent, key, value = match.groups()
        if value is None:
            require(not indent, f"nested section: {row}")
            section = key
        else:
            fields.append(((section + "." if indent else "") + key, value))
    return unique(fields)


def links():
    skip = ("node_modules", "build")
    for page in ROOT.rglob("*.md"):
        if any(part in skip for part in page.relative_to(ROOT).parts):
            continue  # vendored dependencies are not project documentation
        text = page.read_text(encoding="utf-8")
        require(text.count("```") % 2 == 0, f"unclosed fence in {page}")
        for target in re.findall(r"\]\(([^)]+)\)", text):
            if "://" not in target:
                file = (page.parent / target.split("#")[0]).resolve()
                require(file.is_relative_to(ROOT) and file.is_file(), f"{page}: {target}")
    plan = (ROOT / "PLAN.md").read_text(encoding="utf-8")
    tasks = re.findall(r"^- \[[ xX]\] (P\d+\.\d+)", plan, re.M)
    require(len(tasks) == len(set(tasks)) and len(tasks) >= 24, "task IDs")
    print(f"OK local links and {len(tasks)} tasks")


def square(center, radius):
    if radius is None:
        return set()
    x, z = center
    return {(u, v) for u in range(x-radius, x+radius+1)
            for v in range(z-radius, z+radius+1)}


def cells(bounds):
    x, z, last_x, last_z = bounds
    return [(a, b) for b in range(z, last_z+1) for a in range(x, last_x+1)]


def geometry():
    sample = data("scenarios/geometry.json")
    require([g["id"] for g in sample["cases"]] == [f"G{i:02}" for i in range(1,9)], "geometry IDs")
    for g in sample["cases"]:
        new = square(g["center"], g["radius"]) - square(g["center"], g["oldRadius"])
        blocked = set()
        for world, x, z, r in g["obstacles"]:
            if world == sample["space"]:
                blocked.update(square([x, z], r))
        free = len(new - blocked)
        got = [len(new), len(new & blocked), free, free * sample["unitPrice"]]
        require(got == g["expected"], f"{g['id']} {got}")
    d = data("contracts/expand.json")
    a, b = d["given"]["source"], d["given"]["neighbor"]
    q, after = d["preview"], d["after"]
    old = square(a["center"], a["radius"])
    target = square(a["center"], d["intent"]["radius"])
    other = square(b["center"], b["radius"])
    unit = int(policy("default")["territory.price_per_cell"])
    free = target - old - other
    require(d["confirm"]["intent"] == d["intent"] and d["confirm"]["quoteId"] == q["quoteId"], "intent")
    require(q["revision"] == d["given"]["revision"] == d["confirm"]["expectedRevision"] == after["revision"]-1, "version")
    require(set(cells(q["box"])) == target, "target")
    require(target & other == set(cells(q["conflicts"][0]["box"])), "overlap")
    require(len(target & other) == after["frozen"] == q["conflicts"][0]["cells"], "frozen")
    require(q["newCells"] == len(target-old) and q["purchasable"] == len(free), "new")
    require(q["purchasingPower"] == len(target-old)*unit and q["purchaseCost"] == len(free)*unit, "cost")
    require(after["owned"] == len(free | old) and after["available"] == d["given"]["available"] - q["purchaseCost"], "confirm")
    for query in after["queries"]:
        scope = other if query["actorId"] == b["ownerId"] else old | free
        require((tuple(query["point"]) in scope) == (query["result"] == "ALLOW"), "access")
    print("OK G01-G08 and expand contract")


def timing():
    base, demo = policy("default"), policy("showcase")
    require(base.keys() == demo.keys(), "matching profile fields")
    for key in ("bargaining.enabled", "auction.enabled"):
        require(base[key] == "false" and demo[key] == "true", key)
    rows = data("scenarios/timeline.json")["cases"]
    require([r["id"] for r in rows] == [f"T{i:02}" for i in range(1,9)], "timing IDs")
    for t in rows:
        if t["kind"] == "hold":
            state = "NOTICE"
            if t["age"] < int(base["negotiation.min_hold_days"])*86400:
                if t["early"] == "STRICT":
                    state = "WAITING_ELIGIBILITY"
                elif t["olderTarget"]:
                    state = "NOTICE_WITH_VETO"
        else:
            state = "AWAITING_REPLY"
            if not t["returned"] and t["offlineSince"] is not None and t["noticeEnded"]:
                elapsed = t["now"]-t["offlineSince"]
                state = "CARETAKER" if elapsed >= int(base["inactivity.caretaker_days"])*86400 else "PROTECTED"
        require(state == t["expected"], t["id"])
    print("OK policy samples and T01-T08")


def auctions():
    doc = data("scenarios/auction.json")
    lot = cells(doc["lot"])
    require(len(lot) == 51 and lot[21:23] == [(10,-2), (11,-2)], "lot order")
    require([a["id"] for a in doc["cases"]] == [f"A{i:02}" for i in range(1,7)], "auction IDs")
    for case in doc["cases"]:
        book, history, previous, withdrawn = {}, [], 0, 0
        for seq, who, price, qty in case["steps"]:
            require(previous < seq and 0 <= qty <= len(lot), case["id"])
            previous = seq
            if qty == 0:
                p, _, q = book.pop(who)
                withdrawn += p*q
            else:
                require(price >= doc["floorPrice"], "bid floor")
                book[who] = (price, seq, qty)
            queue = []
            for actor, (_, _, count) in sorted(book.items(), key=lambda t: (-t[1][0], t[1][1])):
                queue.extend([actor]*count)
            history.append(queue[:len(lot)].count("me"))
        if "myProvisional" in case:
            require(history == case["myProvisional"], f"provisional {history}")
        require(withdrawn == case.get("withdrawnRefund",0), "withdrawal")
        result, owned, held = [], set(), 0
        for actor, (price, seq, qty) in sorted(book.items(), key=lambda t: (-t[1][0], t[1][1])):
            part = lot[len(owned):len(owned)+qty]
            require(not owned.intersection(part), "duplicate allocation")
            owned.update(part)
            held += qty*price
            result.append([actor,len(part),price*len(part),price*(qty-len(part))])
        require(result == case["expected"], f"{case['id']}: {result}")
        require(len(lot)-len(owned) == case["unallocated"], "unused")
        require(sum(row[2] for row in result) == case["ownerIncome"], "income")
        require(held == sum(row[2]+row[3] for row in result), "conservation")
    print("OK A01-A06, provisional ranks, allocation and ledger totals")


if __name__ == "__main__":
    if sys.version_info < (3, 10):
        raise SystemExit("Python 3.10+ required")
    links()
    geometry()
    timing()
    auctions()
    print("Plan data only. No runtime implementation was tested.")
