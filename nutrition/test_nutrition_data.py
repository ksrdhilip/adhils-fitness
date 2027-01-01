"""Checks the generated NutritionData.kt by reading it back.

    .venv_faceswap/bin/python3 -m unittest nutrition/test_nutrition_data.py
"""
import json
import re
import unittest
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
KOTLIN = ROOT / "core/src/main/kotlin/com/adhils/fitness/core/NutritionData.kt"
FOOD = "id name state kcal protein carbs fat fiber sugar satfat sodium portions aliases category".split()
RECIPE = "id name version yield ingredients portions aliases category".split()
ROLES = {"main", "oil", "ghee", "sugar", "coconut", "milk", "other"}
TAMIL = re.compile(r"[\u0b80-\u0bff]")

DISHES = """idli; plain dosa; masala dosa; rava dosa; ven pongal; upma; medu vada; appam; idiyappam; puttu; poori; chapati;
steamed white rice; brown rice; sambar rice; curd rice; lemon rice; tamarind rice; tomato rice; vegetable biryani; chicken biryani;
mutton biryani; fried rice; parotta; roti; naan; south indian thali; sambar; rasam; dal; coconut chutney; tomato chutney; chicken curry;
chicken 65; fish curry; fish fry; mutton curry; egg curry; paneer butter masala; palak paneer; vegetable poriyal; kootu; avial;
chana masala; rajma; vegetable kurma; curd; papad; filter coffee; milk tea; chai; masala chai; buttermilk; sweet lassi; sundal; murukku;
samosa; pakora; mixture; laddu; jalebi; gulab jamun; payasam; kurma; korma; biryani; dosa; vada; chutney; poriyal; paneer curry; pongal; thali"""
RESTAURANT = """plain-dosa masala-dosa vegetable-biryani chicken-biryani mutton-biryani fried-rice parotta naan chicken-curry chicken-65
paneer-butter-masala medu-vada ven-pongal poori samosa""".split()
COUNTED = """idli; dosa; vada; chapati; roti; poori; appam; samosa; laddu; jalebi; gulab jamun; murukku; papad; parotta; naan""".split("; ")
# Everyday words that must lead to a USDA record.
WORDS = """rice bread pasta oats apple apples orange oranges banana bananas mango mangoes grapes papaya watermelon guava potato potatoes tomato
tomatoes onion onions carrot carrots spinach broccoli cabbage cauliflower cucumber mushroom milk cheese butter ghee paneer tofu yogurt egg eggs
chicken fish salmon tuna prawns shrimp mutton almonds cashews peanuts walnuts oil sugar honey coffee tea pizza burger chocolate""".split() + [
    "peanut butter", "chicken breast", "whey protein", "green tea", "sweet potato", "boiled egg", "ice cream", "french fries"]


def unescape(literal):
    simple = {"t": "\t", "n": "\n", '"': '"', "\\": "\\", "$": "$"}
    return re.sub(r"\\(u[0-9a-f]{4}|.)", lambda m: chr(int(m[1][1:], 16)) if len(m[1]) == 5 else simple[m[1]], literal)


class NutritionDataTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.text = KOTLIN.read_text(encoding="utf-8")
        cls.chunks = {}
        for name in ("foods", "recipes"):
            body = re.search(rf"    val {name}: List<String> = listOf\(\n(.*?)\n    \)\n", cls.text, re.S)[1]
            lines = body.split("\n")
            for line in lines:
                assert re.fullmatch(r'        "(?:[^"\\$]|\\["\\$tn]|\\u[0-9a-f]{4})*",', line), line[:80]
            cls.chunks[name] = [unescape(line.strip()[1:-2]) for line in lines]
        cls.foods = [dict(zip(FOOD, l.split("\t"), strict=True)) for c in cls.chunks["foods"] for l in c.split("\n")]
        cls.recipes = [dict(zip(RECIPE, l.split("\t"), strict=True)) for c in cls.chunks["recipes"] for l in c.split("\n")]
        cls.by_id = {f["id"]: f for f in cls.foods}
        cls.names = defaultdict(list)
        for entry in cls.foods + cls.recipes:
            for term in {entry["name"].lower(), *entry["aliases"].split("|")} - {""}:
                cls.names[term].append(entry)

    def pairs(self, text):
        return [tuple(p.split("=")) for p in text.split(";")] if text else []

    def test_header(self):
        version = re.search(r'const val VERSION = "([^"]+)"', self.text)[1]
        self.assertRegex(version, r"^\d{4}\.\d{2}-\d+$")
        self.assertEqual(version, json.loads((ROOT / "nutrition/sources.json").read_text())["version"])
        self.assertIn('const val SOURCES = "USDA FoodData Central: SR Legacy 2018-04; FNDDS 2021-2023 (2024-10-31)"', self.text)
        self.assertTrue(self.text.startswith("package com.adhils.fitness.core\n"))

    def test_chunks_fit_the_jvm(self):
        for chunk in self.chunks["foods"] + self.chunks["recipes"]:
            self.assertLess(len(chunk), 20_000)
            self.assertLess(len(chunk.encode()), 65_535)
        self.assertLess(sum(map(len, self.chunks.values())), 300)
        self.assertLess(len(self.text.encode()), 700_000)

    def test_food_lines(self):
        self.assertGreater(len(self.foods), 1_200)
        self.assertEqual(len(self.foods), len(self.by_id))
        self.assertEqual(len(self.foods), len({f["name"].lower() for f in self.foods}))
        for food in self.foods:
            with self.subTest(food["id"]):
                self.assertRegex(food["id"], r"^usda-(sr|fndds):\d+$")
                self.assertIn(food["state"], ("raw", "cooked", ""))
                self.assertTrue(food["name"] and food["category"])
                self.assertNotRegex(food["name"] + food["category"], r"[|;=]")
                for column in FOOD[3:11]:
                    self.assertRegex(food[column], r"^(\d+(\.\d)?)?$")
                self.assertLessEqual(float(food["kcal"]), 903)
                self.assertLessEqual(sum(float(food[c]) for c in ("protein", "carbs", "fat")), 101)
                for label, grams in self.pairs(food["portions"]):
                    self.assertTrue(label and float(grams) > 0)

    def test_recipe_lines(self):
        ids = [r["id"] for r in self.recipes]
        self.assertEqual(len(ids), len(set(ids)))
        for recipe in self.recipes:
            with self.subTest(recipe["id"]):
                self.assertRegex(recipe["id"], r"^recipe:[a-z0-9-]+(@restaurant)?$")
                self.assertEqual(recipe["version"], "restaurant" if recipe["id"].endswith("@restaurant") else "homemade")
                parts = [p.split("=") for p in recipe["ingredients"].split(";")]
                totals = dict.fromkeys(("kcal", "protein", "carbs", "fat"), 0.0)
                for food_id, grams, role in parts:
                    self.assertIn(role, ROLES)
                    self.assertGreater(float(grams), 0)
                    for column in totals:
                        self.assertNotEqual(self.by_id[food_id][column], "", f"{food_id} has no {column}")
                        totals[column] += float(self.by_id[food_id][column]) * float(grams) / 100
                self.assertIn("main", {p[2] for p in parts})
                self.assertLessEqual(totals["protein"] + totals["carbs"] + totals["fat"], float(recipe["yield"]))
                self.assertAlmostEqual(4 * totals["protein"] + 4 * totals["carbs"] + 9 * totals["fat"], totals["kcal"], delta=0.15 * totals["kcal"])
                portions = self.pairs(recipe["portions"])
                self.assertTrue(portions and all(label and float(grams) > 0 for label, grams in portions))

    def test_every_dish_has_an_english_and_a_tamil_name(self):
        for dish in re.split(r";\s*", DISHES):
            with self.subTest(dish):
                found = [r for r in self.names[dish] if r.get("version") == "homemade"]
                self.assertEqual(len(found), 1)
                self.assertRegex(found[0]["aliases"], TAMIL)
        ids = {r["id"] for r in self.recipes}
        for slug in RESTAURANT:
            self.assertIn(f"recipe:{slug}@restaurant", ids)

    def test_dish_words_lead_to_the_recipe_with_household_portions(self):
        """The app prefers a USDA record on an equal match, so none may carry the bare name of these dishes."""
        for dish in COUNTED + ["sambar", "dal", "pakora", "upma", "chicken curry", "fish curry", "palak paneer", "curd", "chutney"]:
            with self.subTest(dish):
                self.assertEqual({e["id"].split(":")[0] for e in self.names[dish]}, {"recipe"})
        for dish in COUNTED:
            for recipe in self.names[dish]:
                self.assertIn("1 piece", dict(self.pairs(recipe["portions"])), recipe["id"])
        for word in ("egg", "banana", "apple"):
            labels = {label for f in self.names[word] for label, _ in self.pairs(f["portions"])}
            self.assertTrue(labels & {"1 piece", "1 medium"}, word)

    def test_everyday_words_lead_to_usda_records(self):
        for word in WORDS:
            with self.subTest(word):
                self.assertTrue(any(e["id"].startswith("usda-") for e in self.names[word]))

    def test_aliases(self):
        for entry in self.foods + self.recipes:
            aliases = entry["aliases"].split("|") if entry["aliases"] else []
            self.assertEqual(len(aliases), len(set(aliases)), entry["id"])
            self.assertTrue(all(a and a == a.strip().lower() for a in aliases), entry["id"])
        self.assertEqual([e["name"] for e in self.names["rice"]], ["Rice, white, cooked"])

    def test_missing_is_not_zero(self):
        self.assertTrue(any(f["sugar"] == "" for f in self.foods))
        self.assertEqual(self.by_id["usda-sr:171314"]["carbs"], "0")   # ghee: USDA states zero
        self.assertEqual(self.by_id["usda-sr:171314"]["fat"], "100")
        self.assertEqual(self.by_id["usda-sr:174259"]["sugar"], "")    # raw urad dal: USDA has no sugar value

    def test_known_values(self):
        rice = self.by_id["usda-sr:168878"]
        self.assertEqual([rice[c] for c in FOOD[3:11]], ["130", "2.7", "28.2", "0.3", "0.4", "0.1", "0.1", "1"])
        self.assertIn("1 cup=158", rice["portions"])
        self.assertEqual(self.by_id["usda-fndds:2708346"]["kcal"], "128")


if __name__ == "__main__":
    unittest.main()
