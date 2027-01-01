# Blind evaluation of food-name matching

**This tests names judged by a model. It does not test photos, portions or measured meals.**

## Second run: 150 fresh names, after tuning

- 55 of 150 names were matched. 52 matches were acceptable and 3 were wrong.
- Precision (acceptable / all matched): 52/55 = **94.5%**.
- Three acceptable matches were borderline. If they count as wrong, precision is 49/55 = 89.1%.
- Coverage of all names: 52/150 = 34.7%. Coverage of the 125 ordinary foods: 52/125 = 41.6%.
- Coverage of names that had a suitable record: 52/81 = 64.2%.
- One of the 25 obscure or non-food names got a wrong match. 23 refusals were correct. One name was missed.

| Group | Names | ACCEPTABLE | WRONG | CORRECT-NO-MATCH | MISSED | NO-RECORD |
|---|---|---|---|---|---|---|
| South Indian | 30 | 6 | 2 | 0 | 6 | 16 |
| Other Indian | 20 | 4 | 0 | 0 | 3 | 13 |
| Other cuisines | 75 | 42 | 0 | 0 | 17 | 16 |
| Obscure and non-food | 25 | 0 | 1 | 23 | 1 | 0 |
| **Total** | 150 | 52 | 3 | 23 | 27 | 45 |

### WRONG rows (complete list)

| Name | Matched record | kcal/100 g | Flag | Problem and apparent cause |
|---|---|---|---|---|
| Escamoles | Escarole, cooked | 37 | SPELLING_CORRECTED, 0.85 | Ant larvae matched to a leafy vegetable. An unknown word was "corrected" to a similar one. |
| Coconut rice with curry leaves | Rice, cooked with coconut milk | 267 | EXTRA_DESCRIPTION, 0.90 | "Coconut rice (South Indian)" exists at 200 kcal. Curry leaves point to it. The words were dropped as extra. |
| Buttermilk with curry leaves | Buttermilk | 43 | EXTRA_DESCRIPTION, 0.90 | "Buttermilk (neer mor)" exists at 16 kcal. The same words were dropped. |

All three wrong matches carried a warning.

- Matches with no warning: 47 of 47 acceptable.
- Matches with EXTRA_DESCRIPTION: 3 of 5 acceptable.
- Matches with SPELLING_CORRECTED: 2 of 3 acceptable.

These warning groups are very small. Even so, the app should ask the user to confirm such matches.

Borderline rows, counted as ACCEPTABLE:

- Kara chutney -> Tomato chutney. It is a related chutney, but recipes vary.
- Masala chai -> Masala chai with sugar. The name does not mention sugar.
- Fettucine alfredo -> Pasta with cream sauce, restaurant. This is a general record.

### MISSED rows

The right record was offered as a suggestion for 9 of these 27 names.

| Name | Record it should have hit | Suggested |
|---|---|---|
| Fried egg sunny side up | Egg, whole, fried, NS as to fat | no |
| Steamed broccoli florets | Broccoli, fresh, cooked, no added fat | no |
| Medium rare ribeye steak | Beef, steak, ribeye, NS as to fat eaten | no |
| Tandori roti | Bread, chappatti or roti | no |
| Creamy coleslaw | Coleslaw | yes |
| Plain khichdi with ghee | Khichdi | yes |
| Rava upma with cashews | Upma | no |
| Paniyaram with coconut chutney | Kuzhi paniyaram | no |
| Banana bajji | Bajji | yes |
| Roasted brussels sprouts | Brussels sprouts, fresh, cooked, fat added | no |
| Corn on the cob with butter | Corn, fresh, cooked with butter or margarine | yes |
| Greek yogurt with berries | Yogurt, Greek, fruit, whole milk | no |
| Penne arrabbiata | Pasta with tomato-based sauce, restaurant | no |
| Mango sticky rice with coconut milk | Mango sticky rice | yes |
| Congee with pork | Congee, with meat, poultry, and/or seafood | no |

The other 12: Crispy adai with jaggery -> Adai; Carrot beans poriyal -> Beans poriyal; Spicy potato roast -> Potato, roasted, from fresh, peel not eaten, made with oil; Rice kheer with almonds -> Restaurant, Latino, arroz con leche (rice pudding); BBQ pork ribs -> Pork, ribs; New York cheesecake with strawberries -> Cheesecake, fruit; Roti canai -> Parotta (South Indian); Turkish lentil soup -> Soup, lentil; French onion soup gratinée -> Soup, French onion; Crepe with nutella -> Crepe, chocolate filled; Swedish meatballs with lingonberry jam -> Swedish meatballs with cream or white sauce; Chicken feet in black bean sauce -> Chicken feet.

Patterns in the output:

- Plain adjectives can still block a match: "Crispy", "Creamy", "Steamed", "Roasted", "Plain".
- "With ..." phrases can still block a match.
- Several very common foods were missed: fried egg, ribeye steak, steamed broccoli and coleslaw.
- "Tandori roti" got neither a match nor a suggestion.

### NO-RECORD rows

Five plates have two substantial parts and need splitting: Set dosa with vegetable kurma, Oatmeal with sliced banana, Gnocchi with pesto, Unagi don, Chimichuri steak.

Forty names have no suitable record: Neer dosa, Mint chutney, Vermicelli upma, Vatha kuzhambu, Mor kuzhambu, Brinjal gothsu, Prawn masala curry, Nethili fry (crispy anchovies), Crab masala, Chicken sukka, Pepper chicken dry, Gutti vankaya curry, Pappu charu, Adhirasam, Paruppu payasam, Fresh paneer tikka skewers, Matar paneer, Malai kofta in creamy gravy, Spicy lamb rogan josh, Chicken korma, Jeera rice, Methi thepla, Sabudana khichdi, Crispy pani puri, Bhel puri, Vada pav, Dahi bhalla, Rasgulla, Takoyaki, Dan dan noodles, Pad see ew, Halo-halo, Labneh with olive oil, Manti, Shiro wat, Suya, Bunny chow, Nyama choma, Causa limeña, Patatas bravas.

28 of these 40 names are Indian. Adding records would help them more than tuning the matcher.

## First run: baseline before tuning

This run used 200 different names and an earlier build of the matcher and database.

| Run | Names | Matched | Wrong | Precision | Coverage where a record exists |
|---|---|---|---|---|---|
| First | 200 | 110 | 1 | 99.1% (strict 93.6%) | 109/145 = 75.2% |
| Second | 150 | 55 | 3 | 94.5% (strict 89.1%) | 52/81 = 64.2% |

- The one wrong row was Beef rendang at 392 kcal per 100 g. The name was right, but the recipe yield looked wrong.
- 35 names were missed. Examples: Steamed jasmine rice, Whole wheat chapati, Panner butter masala.
- None of the 30 obscure or non-food names was matched.

The scores do not show that tuning helped or hurt. The names differ, the second list may be harder, and the samples are small. A fair comparison would run both builds on the same unseen list.

## Method

1. A model (Claude) wrote each list before running the matcher on it. No name changed after results were seen.
2. Each list was run once with `:database-builder:matchNames`. The lists are `fixtures/blind-names.tsv` and `fixtures/blind-names-2.tsv`.
3. The same model judged every row. It looked up unmatched names in `datasets/dist/nutrition-core.db`.
4. ACCEPTABLE means the same food with plausible kcal. WRONG means a materially different food or nutrition.
5. MISSED means a suitable record exists. NO-RECORD means none does. CORRECT-NO-MATCH means an obscure or non-food name was rightly refused.

Second list SHA-256: `e61539372264fc89c135fd760ccf6e247dcc65c2b16a919ebe86b0fd6db8e2de`

Second database SHA-256: `ba00009ec19c5be665f4d56072081b92e750dcf10e4b53cea6067b7a85280acf`

## Limits

- This does not test photo recognition, portion estimates or the calories of real meals.
- One model wrote the names and judged the results. No person or dietitian checked them.
- The second run was not fully blind. While judging the first run, the author saw many record names and some aliases in the database.
- The aliases may come from a similar model. Names may then overlap more than real ones would.
- Plausible kcal was judged from general knowledge. Some MISSED and NO-RECORD verdicts are judgement calls.
- The samples are small. With 3 wrong in 55, the true error rate could be well above 5%.
- All names are in English or romanised form.
- Both lists have now been seen. Any score after more tuning needs a fresh list.

## After the second run

The Escamoles error was fixed: a spelling correction of a single word is now only suggested, not applied. The scores above were not recalculated, and the other two wrong rows remain.
