#!/usr/bin/env python3
"""Builds the offline nutrition data (NutritionData.kt) from two USDA FoodData Central downloads.

    python3 -I scripts/build_nutrition_db.py --sr <sr legacy json> --survey <fndds json> \
        --sr-zip <zip> --survey-zip <zip> [--set-version 2027.01-1] [--list]

Every nutrient number comes from the two USDA files. The rules, aliases and recipe templates are in nutrition/.
The output depends only on the inputs. See docs/nutrition-data.md.
"""
import argparse
import hashlib
import json
import os
import re
import sys
import tempfile
import zipfile
from collections import defaultdict
from decimal import ROUND_HALF_UP, Decimal
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DATA = ROOT / "nutrition"
OUT = ROOT / "core/src/main/kotlin/com/adhils/fitness/core/NutritionData.kt"
REPORT = DATA / "recipe-check.tsv"
SOURCES_TEXT = "USDA FoodData Central: SR Legacy 2018-04; FNDDS 2021-2023 (2024-10-31)"

# Column, accepted FoodData Central nutrient ids (first present wins), unit, decimals.
NUTRIENTS = [
    ("kcal", (1008,), "kcal", 1), ("protein", (1003,), "g", 1), ("carbs", (1005,), "g", 1), ("fat", (1004,), "g", 1),
    ("fiber", (1079,), "g", 1), ("sugar", (2000, 1063), "g", 1), ("satfat", (1258,), "g", 1), ("sodium", (1093,), "mg", 0),
]
CORE = 4
MAX_CHARS, MAX_BYTES = 15_000, 60_000   # contract: < 20,000 characters; JVM: 65,535 bytes per constant
MAX_PORTIONS = 4
ROLES = {"main", "oil", "ghee", "sugar", "coconut", "milk", "other"}
CATEGORY_FOR = {}   # food id -> category, from selection.json, where the source category does not fit
STATE_CATEGORIES = {"vegetables", "fruit", "legumes", "grains", "fish", "meat", "poultry", "eggs", "dairy", "nuts"}


def fail(message):
    sys.exit("build_nutrition_db: " + message)


def load(name):
    return json.loads((DATA / name).read_text(encoding="utf-8"))


def sha256(path):
    digest = hashlib.sha256()
    with open(path, "rb") as stream:
        for block in iter(lambda: stream.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def check_download(kind, json_path, zip_path, expected):
    """The zip must be the recorded USDA file, and the JSON must be the member inside it."""
    if sha256(zip_path) != expected["sha256"]:
        fail(f"{zip_path} is not the recorded {expected['title']} download")
    with zipfile.ZipFile(zip_path) as archive:
        member, = [m for m in archive.namelist() if m.endswith(".json")]
        digest = hashlib.sha256()
        with archive.open(member) as stream:
            for block in iter(lambda: stream.read(1 << 20), b""):
                digest.update(block)
    if digest.hexdigest() != sha256(json_path):
        fail(f"{json_path} differs from the JSON inside {zip_path}")


def number(value, decimals):
    text = str(Decimal(repr(value)).quantize(Decimal(1).scaleb(-decimals), rounding=ROUND_HALF_UP))
    return text.rstrip("0").rstrip(".") if "." in text else text


def clean(text):
    return re.sub(r"\s+", " ", re.sub(r"[\t\n|;=]", " ", text)).strip(" ,")


# --- foods ---------------------------------------------------------------------------------------------------------

def nutrients(record):
    found = {}
    for entry in record["foodNutrients"]:
        if entry.get("amount") is not None:
            found[entry["nutrient"]["id"]] = (entry["amount"], entry["nutrient"]["unitName"].lower())
    values = []
    for name, ids, unit, decimals in NUTRIENTS:
        value = next((found[i] for i in ids if i in found), None)
        if value is None:
            values.append("")
            continue
        if value[1] != unit:
            fail(f"{record['fdcId']}: {name} is in {value[1]}, not {unit}")
        values.append(number(value[0], decimals))
    return values


SR_NAME = [
    (r"\s*\(Includes foods for USDA's Food Distribution Program\)", ""), (r",? ?without salt( added)?", ""),
    (r",? ?no salt added", ""), (r"^Spices, ", ""), (r"^Beverages, ", ""), (r"^(Nuts|Seeds|Fish|Crustaceans|Mollusks|Leavening agents), ", ""),
    (r", mature seeds", ""), (r"\s*\(may [^)]*\)", ""), (r"^Chicken, broilers or fryers, ", "Chicken, "), (r"broilers or fryers", ""),
    (r", raw, fresh$", ", raw"), (r", boiled, drained$", ", boiled"), (r"cooked, boiled", "boiled"), (r"cooked, dry heat", "cooked"),
    (r"cooked, moist heat", "cooked"), (r", salad or cooking", ""), (r", (un)?enriched", ""), (r", regular(?=,|$)", ""),
    (r"^Cereals, oats", "Oats"), (r"^Cereals ready-to-eat, ", ""), (r", year round average", ""), (r", all commercial varieties|, all varieties|, all types", ""),
    (r" \(European type, such as Thompson seedless\)", ""), (r", linoleic, \(approx\. 65%\)", ""), (r"\s*\([^)]*boiling[^)]*\)", ""),
    (r", raw \(liquid expressed from grated meat and water\)", ", fresh"), (r" \(liquid expressed from grated meat and water\)", ""),
    (r", raw \(liquid expressed from grated meat\)", ", fresh"), (r", (long-grain|bleached)", ""), (r"\s*\(granular\)", ""),
    (r", trimmed to 1/4\" fat, choice", ""), (r"separable lean", "lean"), (r", unprepared", ", raw"),
]
FNDDS_NAME = [
    (r",? NFS\b", ""), (r"\bBread, naan", "Naan"), (r"^Bread, chappatti or roti", "Chapati or roti"), (r"^Bread, puri", "Puri"),
    (r"^Bread, paratha", "Paratha"), (r"^Biryani with meat", "Biryani with meat"), (r"\s*/\s*restaurant", ""), (r", from restaurant or fast food,\s+", ", "),
    (r"^Nutritional powder mix", "Protein or nutritional powder"), (r"^Potato, french fries", "French fries"), (r"^Fish, (?=stick)", "Fish "),
    (r", from raw$", ""), (r"\"", ""), (r"\s+,", ","), (r"^Firni, Indian pudding", "Firni (Indian pudding)"), (r"^Barfi or Burfi, Indian dessert", "Barfi (burfi)"),
    (r"^Ladoo, round ball", "Ladoo"),
]


def readable(name, rules):
    for pattern, replacement in rules:
        name = re.sub(pattern, replacement, name)
    name = clean(name)
    return name[:1].upper() + name[1:]


def state_of(description, category):
    if category not in STATE_CATEGORIES:
        return ""
    text = description.lower().replace("from raw", "")
    if re.search(r"\b(raw|uncooked)\b", text) or (category in ("grains", "legumes") and re.search(r"\bdry$|\bdry\b(?!.roast)", text)):
        return "raw"
    if re.search(r"\b(cooked|boiled|baked|broiled|roasted|grilled|fried|stewed|steamed|poached|scrambled|rotisserie|sauteed)\b", text) and category != "nuts":
        return "cooked"
    return ""


def amount_text(amount):
    fractions = {0.25: "1/4", 0.33: "1/3", 0.333: "1/3", 0.5: "1/2", 0.75: "3/4", 0.125: "1/8"}
    return fractions.get(round(amount, 3)) or number(amount, 2)


def portions(record, kind):
    """Household measures, only with the gram weights that the source states."""
    candidates = []
    for order, entry in enumerate(sorted(record.get("foodPortions", []), key=lambda p: p.get("sequenceNumber", 0))):
        grams = entry.get("gramWeight") or 0
        if kind == "fndds":
            label = entry.get("portionDescription") or ""
        else:
            unit = (entry.get("measureUnit") or {}).get("name", "undetermined")
            label = " ".join(x for x in ("" if unit == "undetermined" else unit, entry.get("modifier") or "") if x)
            label = re.sub(r"\s*\((?!\d+ fl oz|\d+ oz)[^)]*\)?", "", label)
            label = f"{amount_text(entry.get('amount') or 1)} {label}" if label else ""
        label = clean(re.sub(r"\s*\([^)]*(\"|dia|long|approx)[^)]*\)?", "", label))
        label = re.sub(r" \(no ice\)|, NFS$|, any size\b|,? without refuse", "", label)
        if grams <= 0 or not label or len(label) > 34:
            continue
        if re.search(r"not specified|with ice|NFS|yields|sleeve|inch|guideline|yield from|1 lb|refuse|cubic|per |\bpackage|container|bottle|NLEA|dash", label, re.I):
            continue
        ranks = [r"\bcup\b(?!,)", r"medium|piece|item|slice|egg|fruit|patty|sandwich|fillet|breast|whole|idli|dosa|serving|bowl|glass|can\b|bar\b|each",
                 r"\bcup\b", r"tbsp|tablespoon|large|small|scoop", r"tsp|teaspoon", r"\boz\b"]
        rank = next((i for i, p in enumerate(ranks) if re.search(p, label, re.I)), len(ranks))
        candidates.append((rank, order, label.replace("tablespoon", "tbsp").replace("teaspoon", "tsp"), number(grams, 1)))
    chosen, seen = [], set()
    for _, _, label, grams in sorted(candidates):
        if label.lower() not in seen and len(chosen) < MAX_PORTIONS:
            seen.add(label.lower())
            chosen.append((label, grams))
    if not seen & {"1 piece", "1 medium"}:   # "2 pieces" of a food that the source counts by the egg, fruit or item
        whole = next((g for l, g in chosen if re.fullmatch(r"1 (egg|fruit|item|regular|large|cookie|roll|bun|bagel|nugget)", l)), None)
        if whole:
            chosen.append(("1 piece", whole))
    return chosen


def select(records, kind, config, overrides):
    rules = [(re.compile(r["category"] if kind == "fndds" else "^" + re.escape(r["category"]) + "$"), re.compile(r.get("include", "."), re.I),
              re.compile(r["exclude"], re.I) if r.get("exclude") else None, r["as"]) for r in config["rules"]]
    general = re.compile(config["exclude"], re.I)
    include, drop = set(config["include"]), set(config["drop"])
    prefix = "usda-sr:" if kind == "sr" else "usda-fndds:"
    chosen = {}
    for record in records:
        number_id, description = record["fdcId"], record["description"]
        if kind == "sr":
            source_category = (record.get("foodCategory") or {}).get("description", "")
        else:
            source_category = (record.get("wweiaFoodCategory") or {}).get("wweiaFoodCategoryDescription", "")
        rule = next((r for r in rules if r[0].search(source_category)), None)
        accepted = number_id in include or (
            rule is not None and not general.search(description) and rule[1].search(description) and not (rule[2] and rule[2].search(description)))
        if not accepted or number_id in drop:
            continue
        values = nutrients(record)
        if not all(values[:CORE]):
            if number_id in include:
                fail(f"included record {number_id} {description} lacks energy or a macronutrient")
            continue
        food_id = prefix + str(number_id)
        category = rule[3] if rule else config.get("as", "other")
        if description.startswith("Egg, "):
            category = "eggs"
        category = CATEGORY_FOR.get(food_id, category)
        name = clean(overrides.get(food_id) or readable(description, SR_NAME if kind == "sr" else FNDDS_NAME))
        chosen[food_id] = {"id": food_id, "name": name, "state": state_of(description, category), "values": values, "source": description,
                           "portions": portions(record, kind), "aliases": [], "category": category, "forced": number_id in include}
    missing = include - {int(i.split(":")[1]) for i in chosen} - drop
    if missing:
        fail(f"included {kind} records not found: {sorted(missing)}")
    return chosen


def drop_duplicates(foods, needed):
    """Two records with the same readable name: keep the needed or listed one, then SR Legacy, then the lower id."""
    by_name = defaultdict(list)
    for food in foods.values():
        by_name[food["name"].lower()].append(food)
    for same in by_name.values():
        same.sort(key=lambda f: (f["id"] not in needed, not f["forced"], f["id"].startswith("usda-fndds"), f["id"]))
        for extra in same[1:]:
            if extra["id"] in needed:
                fail(f"two needed foods share the name {extra['name']!r}: give one a name in selection.json")
            del foods[extra["id"]]


# --- aliases, recipes ------------------------------------------------------------------------------------------------

def check_text(value, what):
    if not value or value != clean(value):
        fail(f"{what} has a reserved character or stray space: {value!r}")
    return value


def add_aliases(foods, groups):
    for group in groups:
        for food_id in group["ids"]:
            if food_id not in foods:
                fail(f"alias group {group['aliases'][0]!r} names {food_id}, which is not in the subset")
            for alias in group["aliases"]:
                if check_text(alias, "alias") != alias.lower():
                    fail(f"alias {alias!r} is not lower case")
                if alias not in foods[food_id]["aliases"] and alias != foods[food_id]["name"].lower():
                    foods[food_id]["aliases"].append(alias)


def build_recipes(source, foods):
    recipes, keys, seen = [], source["foods"], set()
    for item in source["recipes"]:
        slug = item["slug"]
        if not re.fullmatch(r"[a-z0-9-]+", slug):
            fail(f"bad recipe slug {slug!r}")
        for version in ("homemade", "restaurant"):
            if version not in item:
                continue
            body = item[version]
            recipe_id = f"recipe:{slug}" + ("@restaurant" if version == "restaurant" else "")
            if recipe_id in seen:
                fail(f"duplicate recipe {recipe_id}")
            seen.add(recipe_id)
            parts = []
            for key, grams, role in body["ingredients"]:
                if key not in keys or role not in ROLES or not grams > 0:
                    fail(f"{recipe_id}: bad ingredient {key!r}, {grams}, {role!r}")
                if keys[key] not in foods:
                    fail(f"{recipe_id}: {key} -> {keys[key]} is not in the subset")
                parts.append((keys[key], grams, role))
            if len({p[0] for p in parts}) != len(parts):
                fail(f"{recipe_id}: an ingredient is listed twice")
            if not body.get("note"):
                fail(f"{recipe_id}: no note about its assumptions")
            name = item["name"] if version == "homemade" else item["name"] + " (restaurant)"
            aliases = [check_text(a, "alias") for a in item["aliases"] if a != name.lower()]
            if any(a != a.lower() for a in aliases):
                fail(f"{recipe_id}: aliases must be lower case")
            recipes.append({"id": recipe_id, "name": check_text(name, "name"), "version": version, "yield": body["yield_g"], "parts": parts,
                            "portions": [(check_text(l, "portion"), g) for l, g in body["portions"]], "aliases": aliases,
                            "category": item["category"], "compare": item.get("compare"), "family": slug, "related": item.get("related", [])})
    return recipes


def check_aliases(foods, recipes, groups):
    """An exact name or alias may lead to several entries only when they are forms or versions of the same thing."""
    parent = {}

    def root(x):
        parent.setdefault(x, x)
        while parent[x] != x:
            x = parent[x]
        return x

    for group in groups:
        for food_id in group["ids"][1:]:
            parent[root(food_id)] = root(group["ids"][0])
    for recipe in recipes:
        for other in [recipe["compare"], *recipe["related"]]:
            if other:
                if other not in foods:
                    fail(f"{recipe['id']} refers to {other}, which is not in the subset")
                parent[root(other)] = root(recipe["family"])
        parent[root(recipe["id"])] = root(recipe["family"])
    owners = defaultdict(set)
    for entry in [*foods.values(), *recipes]:
        for term in {entry["name"].lower(), *entry["aliases"]}:
            owners[term].add(entry["id"])
    problems = [f"{term!r}: {sorted(ids)}" for term, ids in sorted(owners.items()) if len({root(i) for i in ids}) > 1]
    if problems:
        fail("aliases shared by unrelated entries:\n  " + "\n  ".join(problems))


def check_recipes(recipes, foods):
    rows, problems = [], []
    for recipe in recipes:
        totals = [0.0] * CORE
        for food_id, grams, _ in recipe["parts"]:
            for i in range(CORE):
                totals[i] += float(foods[food_id]["values"][i]) * grams / 100
        kcal, protein, carbs, fat = (t * 100 / recipe["yield"] for t in totals)
        atwater = 4 * protein + 4 * carbs + 9 * fat
        gap = (atwater - kcal) / kcal * 100
        if protein + carbs + fat > 100:
            problems.append(f"{recipe['id']}: macronutrients exceed 100 g per 100 g")
        if abs(gap) > 15:
            problems.append(f"{recipe['id']}: 4/4/9 energy differs by {gap:.0f}%")
        label, grams = recipe["portions"][0]
        usda = float(foods[recipe["compare"]]["values"][0]) if recipe["compare"] else None
        rows.append([recipe["id"], recipe["yield"], f"{kcal:.0f}", f"{protein:.1f}", f"{carbs:.1f}", f"{fat:.1f}", f"{gap:+.0f}%", label, grams, f"{kcal * grams / 100:.0f}",
                     recipe["compare"] or "", "" if usda is None else f"{usda:.0f}", "" if usda is None else f"{(kcal - usda) / usda * 100:+.0f}%"])
        if not 5 <= kcal <= 650:
            problems.append(f"{recipe['id']}: {kcal:.0f} kcal per 100 g is not plausible")
    if problems:
        fail("recipe checks failed:\n  " + "\n  ".join(problems))
    header = ["recipe", "yield_g", "kcal_100g", "protein_g", "carbs_g", "fat_g", "atwater_gap", "portion", "portion_g", "portion_kcal", "fndds_id", "fndds_kcal", "difference"]
    return [header] + rows


# --- output ----------------------------------------------------------------------------------------------------------

def food_line(food):
    return "\t".join([food["id"], food["name"], food["state"], *food["values"], ";".join(f"{l}={g}" for l, g in food["portions"]), "|".join(food["aliases"]), food["category"]])


def recipe_line(recipe):
    return "\t".join([recipe["id"], recipe["name"], recipe["version"], number(recipe["yield"], 1),
                      ";".join(f"{i}={number(g, 2)}={r}" for i, g, r in recipe["parts"]),
                      ";".join(f"{l}={number(g, 1)}" for l, g in recipe["portions"]), "|".join(recipe["aliases"]), recipe["category"]])


def chunks(lines):
    result, current = [], ""
    for line in lines:
        joined = line if not current else current + "\n" + line
        if len(joined) > MAX_CHARS or len(joined.encode()) > MAX_BYTES:
            result.append(current)
            joined = line
        current = joined
    return result + ([current] if current else [])


def literal(text):
    for raw, escaped in (("\\", "\\\\"), ('"', '\\"'), ("$", "\\$"), ("\t", "\\t"), ("\n", "\\n")):
        text = text.replace(raw, escaped)
    if not text.isprintable():
        text = "".join(c if c.isprintable() else "".join(f"\\u{u:04x}" for u in [ord(c)]) for c in text)
    return f'"{text}"'


def write_atomically(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    handle, temporary = tempfile.mkstemp(dir=path.parent, prefix="." + path.name, suffix=".tmp")
    try:
        with os.fdopen(handle, "w", encoding="utf-8", newline="\n") as stream:
            stream.write(text)
        os.chmod(temporary, 0o644)
        os.replace(temporary, path)
    except BaseException:
        os.unlink(temporary)
        raise


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--sr", required=True, type=Path)
    parser.add_argument("--survey", required=True, type=Path)
    parser.add_argument("--sr-zip", type=Path, help="default: the zip next to --sr")
    parser.add_argument("--survey-zip", type=Path, help="default: the zip next to --survey")
    parser.add_argument("--set-version", help="version for changed content; needed whenever a value changes")
    parser.add_argument("--list", action="store_true", help="only print the selected foods")
    options = parser.parse_args()

    sources = load("sources.json")
    for kind, path, archive in (("sr", options.sr, options.sr_zip), ("survey", options.survey, options.survey_zip)):
        check_download(kind, path, archive or next(iter(sorted(path.parent.glob("*.zip"))), path.parent / "missing.zip"), sources["files"][kind])
    selection, alias_groups, recipe_source = load("selection.json"), load("aliases.json")["groups"], load("recipes.json")
    CATEGORY_FOR.update(selection.get("categories", {}))
    names = selection["names"]
    foods = select(json.loads(options.sr.read_text(encoding="utf-8"))["SRLegacyFoods"], "sr", selection["sr"], names)
    foods |= select(json.loads(options.survey.read_text(encoding="utf-8"))["SurveyFoods"], "fndds", selection["fndds"], names)
    needed = set(recipe_source["foods"].values()) | {i for g in alias_groups for i in g["ids"]} | {r["compare"] for r in recipe_source["recipes"] if r.get("compare")}
    drop_duplicates(foods, needed)
    if options.list:
        for food in sorted(foods.values(), key=lambda f: (f["category"], f["name"])):
            print(food["category"], food["id"], food["name"], food["state"], food["values"][0], food["portions"], sep="\t")
        return
    add_aliases(foods, alias_groups)
    recipes = build_recipes(recipe_source, foods)
    check_aliases(foods, recipes, alias_groups)
    table = check_recipes(recipes, foods)

    food_lines = [food_line(f) for f in sorted(foods.values(), key=lambda f: (f["category"], f["name"].lower(), f["id"]))]
    recipe_lines = [recipe_line(r) for r in recipes]
    for line, width in [(l, 14) for l in food_lines] + [(l, 8) for l in recipe_lines]:
        if line.count("\t") != width - 1 or "\n" in line:
            fail(f"malformed line: {line!r}")
    digest = hashlib.sha256("\n".join(food_lines + ["--"] + recipe_lines).encode()).hexdigest()
    if options.set_version:
        if not re.fullmatch(r"\d{4}\.\d{2}-\d+", options.set_version):
            fail("a version looks like 2026.12-1")
        sources["version"] = options.set_version
    elif sources["content_sha256"] != digest:
        fail(f"the content changed since version {sources['version']}: pass --set-version with a new version")
    sources["content_sha256"] = digest

    def block(name, lines):
        return f"    val {name}: List<String> = listOf(\n" + "".join(f"        {literal(c)},\n" for c in chunks(lines)) + "    )\n"

    text = (
        "package com.adhils.fitness.core\n\n/** Generated by scripts/build_nutrition_db.py. Do not edit. */\ninternal object NutritionData {\n"
        f'    const val VERSION = "{sources["version"]}"\n    const val SOURCES = "{SOURCES_TEXT}"\n'
        + block("foods", food_lines) + block("recipes", recipe_lines) + "}\n")
    write_atomically(OUT, text)
    write_atomically(REPORT, "\n".join("\t".join(map(str, row)) for row in table) + "\n")
    write_atomically(DATA / "sources.json", json.dumps(sources, indent=2, ensure_ascii=False) + "\n")
    for row in table:
        print("  ".join(str(cell).ljust(w) for cell, w in zip(row, (33, 7, 9, 9, 7, 6, 11, 18, 9, 12, 18, 10, 10))).rstrip())
    print(f"\nversion {sources['version']}: {len(foods)} foods, {len(recipes)} recipes, "
          f"{sum(1 for f in foods.values() for _ in f['aliases'])} food aliases, {len(text.encode()):,} bytes")


if __name__ == "__main__":
    main()
