package com.adhils.fitness

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.adhils.fitness.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** A nearly full-screen form, because these are too long for a small dialog. */
@Composable
fun FormDialog(title: String, onDismiss: () -> Unit, action: String?, enabled: Boolean, onAction: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().widthIn(max = 620.dp).fillMaxHeight(.94f).padding(12.dp), shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.imePadding()) {
                Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Close, "Close") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
                if (action != null) Box(Modifier.padding(16.dp)) { PrimaryButton(action, enabled, onAction) }
            }
        }
    }

/** Offline search over the bundled foods and the user's own. */
@Composable
fun FoodSearchDialog(state: AppState, title: String = "Find a food", onPick: (FoodRecord) -> Unit, onManual: (() -> Unit)? = null, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val mine = remember(state.memory) { state.memory.foods.mapNotNull { it.record() } }
    var searched by remember { mutableStateOf("") }
    val found = produceState(emptyList<FoodRecord>(), query, mine) {
        // Typing stays smooth: the database is read in the background, once the user pauses.
        if (query.isNotBlank()) delay(120)
        value = withContext(Dispatchers.Default) { val q = FoodIndex.normal(query); (mine.filter { r -> q.isNotEmpty() && (r.aliases + r.name).any { q in FoodIndex.normal(it) } } + FoodIndex.search(query, 40)).distinctBy { it.id } }
        searched = query
    }.value
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().widthIn(max = 620.dp).fillMaxHeight(.94f).padding(12.dp), shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Close, "Close") } }
                OutlinedTextField(query, { query = it.take(60) }, label = { Text("Idli, sambar, banana, இட்லி…") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.weight(1f)) {
                    items(found, key = { it.id }) { r ->
                        Surface(onClick = { onPick(r) }, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                            Column(Modifier.padding(vertical = 8.dp).semantics(mergeDescendants = true) {}) {
                                Text(r.name, fontWeight = FontWeight.SemiBold)
                                SmallLabel("${r.per100.kcal?.let { "${it.roundToInt()} kcal per 100 g" } ?: "Calories not known"} · ${r.origin}" + (r.state?.let { if (it == "raw") " · raw" else "" } ?: ""))
                            }
                        }
                        HorizontalDivider()
                    }
                    if (query.isNotBlank() && searched == query && found.isEmpty()) item { Text("No match. Try another spelling, or type the values yourself.", Modifier.padding(vertical = 12.dp)) }
                }
                onManual?.let { TextButton(onClick = it, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Type calories instead") } }
                SmallLabel(FoodIndex.SOURCES + ". Recipes are estimates.")
            }
        }
    }
}

private class Draft(val item: FoodItem) {
    private val gramsAtFirst = item.grams?.let(::decimalPlain).orEmpty()
    var grams by mutableStateOf(item.grams?.let(::decimalPlain).orEmpty()); var kcal by mutableStateOf(item.direct?.kcal?.roundToInt()?.toString().orEmpty()); var record: FoodRecord? by mutableStateOf(item.foodId?.let(FoodIndex::byId))
    fun result(): FoodItem? {
        // Untouched text keeps the exact stored weight, which has more decimals than are shown.
        if (item.per100 != null && item.grams != null && grams == gramsAtFirst) return item
        if (item.per100 != null) { val g = grams.number()?.takeIf { it in 0.1..5000.0 } ?: return null; return if (g == item.grams) item else item.copy(grams = g, adjusted = true, low = null, high = null, usualPortion = null) }
        val k = kcal.number()?.takeIf { it <= 9999 } ?: return null
        // The other values were estimated for the old number, so they no longer fit.
        return if (k.roundToInt() == item.direct?.kcal?.roundToInt()) item else item.copy(direct = Nutrients(kcal = k), source = ValueSource.USER, adjusted = true, low = null, high = null)
    }
}

/** Every food in an entry with its weight. Totals follow each change at once. Also used for the user's own meals and recipes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FoodEditor(state: AppState, vm: FitnessViewModel, entry: FoodEntry?, start: List<FoodItem>, meal: MyFood? = null, asMeal: Boolean = meal != null, onTotals: (() -> Unit)?, onDismiss: () -> Unit) {
    val id = remember { newId() }
    var name by remember { mutableStateOf(meal?.name ?: entry?.name.orEmpty()) }
    val drafts = remember { mutableStateListOf<Draft>().apply { addAll((meal?.items ?: entry?.items?.ifEmpty { null } ?: start).map(::Draft)) } }
    var servings by remember { mutableStateOf(decimalPlain(meal?.servings ?: entry?.servings ?: 1.0)) }
    var cooked by remember { mutableStateOf(meal?.yieldGrams?.let(::decimalPlain).orEmpty()) }
    var adding by remember { mutableStateOf(start.isEmpty() && entry == null && meal == null) }
    var swapping by remember { mutableStateOf<Draft?>(null) }
    val items = drafts.map { it.result() }; val known = items.filterNotNull(); val q = servings.number()?.takeIf { it in (if (asMeal) 0.1 else 0.01)..99.0 }
    val sum = Nutrients.sum(known.map { it.nutrients }); val ready = drafts.isNotEmpty() && items.none { it == null } && q != null && sum.kcal != null
    fun add(r: FoodRecord, grams: Double? = null) { drafts += Draft(NutritionEngine.fromRecord(r, grams ?: r.portions.firstOrNull { it.label.startsWith("1 ") }?.grams ?: 100.0)); if (name.isBlank()) name = r.name.take(80) }
    FormDialog(if (asMeal) (if (meal == null) "New recipe or meal" else "Edit saved meal") else if (entry == null) "Add food" else "Edit food", onDismiss, if (asMeal) "Save meal" else if (entry == null) "Add to diary" else "Save changes", ready && name.isNotBlank(), {
        when {
            asMeal -> vm.saveMeal((meal ?: MyFood(id = id, name = name, kind = MyFoodKind.RECIPE, items = known, updatedAt = 0)).copy(name = name, items = known, servings = q!!, yieldGrams = cooked.number()?.takeIf { it >= 1 }))
            entry == null -> vm.addItems(name, known, q!!, id)
            else -> vm.editItems(entry.id, name, known, q!!)
        }
        onDismiss()
    }) {
        OutlinedTextField(name, { name = it.take(80) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        drafts.forEach { d ->
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val now = d.result()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(d.item.name, fontWeight = FontWeight.SemiBold)
                            SmallLabel((now ?: d.item).let { i -> listOfNotNull(if (i.adjusted && i.source == ValueSource.USER) "Your value" else i.source.label, d.record?.origin?.takeIf { i.source == ValueSource.DATABASE }, "your portion".takeIf { i.adjusted && i.source != ValueSource.USER }, i.usualPortion?.let { "usual portion used" }, i.preparation).joinToString(" · ") })
                            d.item.doubt?.let { Text("Calculated as “$it”. Is that right? If not, choose Change food.", style = MaterialTheme.typography.bodySmall) }
                        }
                        Text(now?.nutrients?.kcal?.let { "${it.roundToInt()} kcal" } ?: "–", fontWeight = FontWeight.Bold)
                        IconButton(onClick = { drafts.remove(d) }, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Delete, "Remove ${d.item.name}") }
                    }
                    if (d.item.per100 != null) NumberField(d.grams, "Weight in grams", { d.grams = it }, problem = now == null) else NumberField(d.kcal, "Calories (no weight known)", { d.kcal = it }, problem = now == null)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        d.record?.let { r -> (r.portions.take(4) + state.memory.measures.map { Portion(it.key, it.value) }.take(3)).forEach { p -> AssistChip(onClick = { d.grams = decimalPlain(p.grams) }, label = { Text("${p.label} · ${decimalPlain(p.grams)} g") }) } }
                        AssistChip(onClick = { swapping = d }, label = { Text("Change food") })
                        // The same dish as cooked at home or in a restaurant.
                        d.record?.let { r -> remember(r.id) { FoodIndex.otherVersion(r) } }?.let { other -> AssistChip(onClick = { d.grams.number()?.takeIf { it in 0.1..5000.0 }?.let { g -> drafts[drafts.indexOf(d)] = Draft(NutritionEngine.fromRecord(other, g).copy(adjusted = true)) } }, label = { Text(if (other.id.endsWith("@restaurant")) "Restaurant version" else "Home version") }) }
                        if (!asMeal && d.item.foodId != null && now != null && (now.adjusted || entry?.photo != null)) AssistChip(onClick = { vm.rememberPortion(now) }, label = { Text("Remember 1 ${now.unit?.takeIf { it.isNotBlank() } ?: "portion"} = ${decimalPlain(NutritionEngine.round1((now.grams ?: 0.0) / (now.quantity?.takeIf { it > 0 } ?: 1.0)))} g") })
                    }
                }
            }
        }
        OutlinedButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text(if (asMeal) "Add ingredient" else "Add food") }
        SmallLabel("Cooked with more than usual?")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Triple("+1 tsp oil", listOf("vegetable oil", "oil", "sunflower oil"), 4.5), Triple("+1 tsp ghee", listOf("ghee"), 4.5), Triple("+1 tsp sugar", listOf("sugar", "white sugar"), 4.0)).forEach { (label, names, g) ->
                remember(label) { FoodIndex.match(names) }?.let { r -> AssistChip(onClick = { val old = drafts.firstOrNull { it.item.foodId == r.id }; if (old == null) add(r, g) else old.grams = decimalPlain((old.grams.number() ?: 0.0) + g) }, label = { Text(label) }) }
            }
        }
        NumberField(servings, if (asMeal) "Makes how many servings" else "Servings", { servings = it }, problem = q == null)
        if (asMeal) { NumberField(cooked, "Weight after cooking in grams (optional)", { cooked = it }); SmallLabel("With the cooked weight you can log any weighed portion. Cooking adds or drives off water, so it differs from the ingredients' weight.") }
        val factor = q?.let { if (asMeal) 1 / it else it } ?: 1.0; val total = sum * factor
        Text(if (sum.kcal == null || q == null) "Fill in the amounts to see the total." else "${grouped((sum.kcal!! * factor).roundToInt())} kcal" + if (asMeal) " per serving" else "", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (sum.kcal != null) SmallLabel(listOf(Nutrient.PROTEIN, Nutrient.CARBS, Nutrient.FAT, Nutrient.FIBER).joinToString(" · ") { "${it.label} ${amount(it, total[it]).lowercase()}" })
        onTotals?.let { TextButton(onClick = it, modifier = Modifier.heightIn(min = 48.dp)) { Text("Type calories and macros instead") } }
        if (entry != null) TextButton(onClick = { vm.removeFood(entry.id); onDismiss() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Remove entry", color = MaterialTheme.colorScheme.error) }
    }
    if (adding) FoodSearchDialog(state, onPick = { add(it); adding = false }, onManual = if (entry == null && !asMeal && drafts.isEmpty()) onTotals else null, onDismiss = { adding = false; if (drafts.isEmpty() && entry == null && meal == null && !asMeal) onDismiss() })
    swapping?.let { d -> FoodSearchDialog(state, "Change ${d.item.name}", onPick = { r ->
        val g = d.grams.number()?.takeIf { it in 0.1..5000.0 } ?: r.portions.firstOrNull()?.grams ?: 100.0
        drafts.indexOf(d).takeIf { it >= 0 }?.let { drafts[it] = Draft(NutritionEngine.fromRecord(r, g).copy(quantity = d.item.quantity, unit = d.item.unit, adjusted = true)) }; swapping = null
    }, onDismiss = { swapping = null }) }
}

/** Calories with optional macros. What is left empty stays unknown and is never counted as zero. */
@Composable
fun TotalsDialog(vm: FitnessViewModel, entry: FoodEntry?, product: Product? = null, label: LabelReading? = null, gtin: String? = null, onDismiss: () -> Unit) {
    val id = remember { newId() }
    // Labels and products are per 100 g or per serving; the weight eaten turns them into an amount.
    val weighed = product != null || label?.basis in setOf("100g", "100ml"); val base = product?.per100 ?: label?.nutrients ?: entry?.perServing ?: Nutrients()
    var name by remember { mutableStateOf(entry?.name ?: product?.let { p -> listOfNotNull(p.brand, p.name).joinToString(" ").take(80) } ?: label?.name.orEmpty()) }
    val texts = remember { mutableStateMapOf<Nutrient, String>().apply { Nutrient.entries.forEach { n -> base[n]?.let { put(n, decimalPlain(it)) } } } }
    var servings by remember { mutableStateOf(decimalPlain(entry?.servings ?: 1.0)) }
    var grams by remember { mutableStateOf(decimalPlain(product?.servingGrams ?: label?.servingGrams ?: label?.servingMl ?: 100.0)) }
    // With the weight of a serving, values per serving can also be used for any other weight.
    var servingWeight by remember { mutableStateOf(label?.servingGrams?.takeIf { label.basis == "serving" }?.let(::decimalPlain).orEmpty()) }
    var keep by remember { mutableStateOf(gtin != null || product != null) }
    // Untouched text keeps the exact stored value, which may have more decimals than are shown.
    val n = Nutrients.of { x -> texts[x]?.let { t -> base[x]?.takeIf { decimalPlain(it) == t } ?: t.number() } }; val scan = product != null || label != null || gtin != null
    val q = servings.number()?.takeIf { it in 0.01..99.0 }; val g = grams.number()?.takeIf { it in 0.1..5000.0 }
    val one = if (weighed) g?.let { n * (it / 100) } else n; val kcal = one?.kcal?.roundToInt()?.takeIf { it in 0..9999 }
    val volume = product?.perVolume == true || label?.basis == "100ml"
    val sw = servingWeight.number()?.takeIf { it in 0.1..5000.0 }; val swOk = servingWeight.isBlank() || sw != null
    val checked = if (!scan) null else PackagedFood.check(n, if (!weighed) "serving" else if (volume) "100ml" else "100g", sw)
    FormDialog(if (scan) "Check the values" else if (entry == null) "Type calories" else "Edit totals", onDismiss, if (entry == null) "Add to diary" else "Save changes", name.isNotBlank() && kcal != null && q != null && (weighed || !scan || swOk), {
        val source = if (scan) (if (product != null) ValueSource.DATABASE else ValueSource.LABEL) else ValueSource.USER
        if (scan) {
            val item = FoodItem(name = name.trim(), grams = if (weighed) g else sw, foodId = product?.foodId, dataVersion = product?.let { it.published ?: it.source }, source = if (product != null && n != product.per100) ValueSource.USER else source,
                per100 = if (weighed) n else checked?.per100, direct = if (weighed || checked?.per100 != null) null else n)
            vm.addItems(name, listOf(item), q!!, id)
            if (keep) vm.saveMeal(MyFood(name = name, kind = MyFoodKind.PRODUCT, items = listOf(item.copy(id = newId())), yieldGrams = item.grams, barcode = product?.gtin ?: gtin, updatedAt = 0))
        } else if (entry == null) vm.addTotals(id, name, kcal!!, n, q!!) else vm.editTotals(entry.id, name, kcal!!, n, q!!)
        onDismiss()
    }) {
        if (scan) Text(when { product != null -> "From ${product.source}. Compare it with the package before you save."; label != null -> "Read from your photo. Compare each number with the label before you save."; else -> "Type the values from the package. They are remembered for this barcode." })
        else if (entry != null && entry.items.isNotEmpty()) Text("Changing a number here replaces the list of foods with your totals.")
        product?.note?.let { SmallLabel(it) }
        OutlinedTextField(name, { name = it.take(80) }, label = { Text("Food or meal") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        SmallLabel(if (weighed) "PER 100 ${if (volume) "ML" else "G"}" else "PER SERVING" + (label?.servingText?.let { " · $it" } ?: ""))
        Nutrient.entries.forEach { x -> NumberField(texts[x].orEmpty(), "${x.label} (${x.unit})" + if (x == Nutrient.KCAL) "" else ", optional", { texts[x] = it }) }
        if (scan && !weighed) NumberField(servingWeight, "Weight of one serving in grams, optional", { servingWeight = it }, problem = !swOk)
        checked?.problem?.let { Text("$it Please check.", color = MaterialTheme.colorScheme.error) }
        if (weighed) NumberField(grams, "How much is one serving (${if (volume) "mL" else "g"})", { grams = it }, problem = g == null)
        NumberField(servings, "Servings", { servings = it }, problem = q == null)
        if (scan) Toggle("Keep in my meals", "Then it also works offline", keep) { keep = it }
        Text(if (kcal == null || q == null) "Enter calories and servings to see the total." else "${grouped((kcal * q).roundToInt())} kcal", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (entry != null) TextButton(onClick = { vm.removeFood(entry.id); onDismiss() }) { Text("Remove entry", color = MaterialTheme.colorScheme.error) }
    }
}

/** Favorites, saved meals, recent foods and everything the app has learned, with a way to forget each. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MyMealsDialog(state: AppState, vm: FitnessViewModel, onEdit: (MyFood?) -> Unit, onDismiss: () -> Unit) {
    val m = state.memory; var clear by remember { mutableStateOf(false) }; var unit by remember { mutableStateOf("bowl") }; var grams by remember { mutableStateOf("") }
    val taps = remember { Taps() }
    val recent = remember(state.diary) { DiaryRules.savedMeals(state.diary) }
    FormDialog("My meals", onDismiss, null, true, {}) {
        OutlinedButton(onClick = { onEdit(null) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Create a recipe or meal") }
        val saved = m.foods.sortedWith(compareByDescending<MyFood> { it.favorite }.thenBy { it.name.lowercase() })
        if (saved.isNotEmpty()) SectionTitle("Saved")
        saved.forEach { f -> MealRow(f.id, taps, f.name, listOfNotNull(f.nutrients.kcal?.let { "${grouped(it.roundToInt())} kcal per serving" }, "used for photos of “${f.aliases.joinToString()}”".takeIf { f.aliases.isNotEmpty() }).joinToString(" · "), { vm.logMeal(f, 1.0, it) }) {
            IconButton(onClick = { vm.favoriteMeal(f.id, !f.favorite) }, modifier = Modifier.size(48.dp)) { Icon(if (f.favorite) Icons.Default.Star else Icons.Default.StarBorder, if (f.favorite) "Remove ${f.name} from favorites" else "Add ${f.name} to favorites") }
            IconButton(onClick = { onEdit(f) }, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Edit, "Edit ${f.name}") }
            IconButton(onClick = { vm.forgetLearned(f.id) }, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Delete, "Forget ${f.name}") }
        } }
        SectionTitle("Recently eaten")
        if (recent.isEmpty()) Text("Foods you log will appear here.")
        recent.forEach { e -> MealRow("${e.name.lowercase()} ${e.kcalPerServing}", taps, e.name, "${if (e.estimated) "≈ " else ""}${e.kcalPerServing} kcal · ${e.valueSource.label}", { vm.logAgain(e, e.servings, it) }) {} }
        SectionTitle("Remembered portions", "Used only for that food, in later photos")
        if (m.portions.isEmpty()) SmallLabel("Correct a weight in an entry, then choose “Remember this portion”.")
        m.portions.forEach { p -> Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(p.name); SmallLabel("${decimalPlain(p.grams)} g") }; TextButton(onClick = { vm.forgetLearned(p.id) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Forget") } } }
        SectionTitle("My bowls and plates", "Weigh them once with your usual food")
        m.measures.forEach { (k, v) -> Row(verticalAlignment = Alignment.CenterVertically) { Text("1 $k = ${decimalPlain(v)} g", Modifier.weight(1f)); TextButton(onClick = { vm.setMeasure(k, null) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Remove") } } }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { MemoryRules.suggestedMeasures.forEach { FilterChip(selected = unit == it, onClick = { unit = it }, label = { Text(it) }) } }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { NumberField(grams, "Grams in 1 $unit", { grams = it }, Modifier.weight(1f)); Button(onClick = { vm.setMeasure(unit, grams.number()); grams = "" }, enabled = grams.number() != null) { Text("Save") } }
        if (m != FoodMemory()) TextButton(onClick = { clear = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Clear everything learned", color = MaterialTheme.colorScheme.error) }
        SmallLabel("Kept for this profile on this phone, and synced only if you turn that on. With a food photo, the names of up to 10 saved meals are sent as hints; your diary isn't.")
    }
    if (clear) AlertDialog(onDismissRequest = { clear = false }, title = { Text("Clear everything learned?") }, text = { Text("Removes this profile's saved meals, recipes, products, remembered portions and measures. Your food diary stays.") },
        confirmButton = { TextButton(onClick = { vm.clearMemory(); clear = false }) { Text("Clear") } }, dismissButton = { TextButton(onClick = { clear = false }) { Text("Cancel") } })
}
@Composable
private fun MealRow(key: String, taps: Taps, name: String, detail: String, onLog: (String) -> Unit, actions: @Composable () -> Unit) {
    val done = taps.logged(key)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(name, fontWeight = FontWeight.SemiBold); SmallLabel(detail) }
        actions()
        TextButton(onClick = { taps.log(key, onLog) }, enabled = !done, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Log $name" }) { Text(if (done) "Logged" else "Log") }
    }
}

@Composable
fun SaveUsualDialog(vm: FitnessViewModel, entry: FoodEntry, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(entry.name) }; var photos by remember { mutableStateOf(false) }; // Without weights a saved meal can't be scaled to the portion in a photo.
    val seen = entry.estimate?.name?.takeIf { it.isNotBlank() && entry.items.isNotEmpty() && entry.items.all { i -> i.grams != null } }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Save as my usual meal") }, text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(name, { name = it.take(80) }, label = { Text("Name, for example My filter coffee") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (seen != null) Toggle("Use for photos of “$seen”", "Leave off if you also eat other versions", photos) { photos = it }
    } }, confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { vm.saveAsUsual(entry, name, photos); onDismiss() }) { Text("Save") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

/** Barcode or label. Nothing is saved until the user has checked the values. */
@Composable
fun ScanDialog(state: AppState, vm: FitnessViewModel, onDismiss: () -> Unit) {
    val scan by vm.labelResult.collectAsState(); var code by remember { mutableStateOf("") }; var gtin by remember { mutableStateOf<String?>(null) }; var typing by remember { mutableStateOf(false) }
    val close = { vm.labelResult.value = null; onDismiss() }
    fun lookUp(text: String) { gtin = PackagedFood.barcode(text); val own = state.memory.foods.firstOrNull { Barcode.same(it.barcode, gtin) }; if (own != null) { vm.logMeal(own, 1.0, newId()); vm.notice.value = "Added ${own.name} from your products."; close() } else vm.lookUpBarcode(text) }
    when (val s = scan) {
        is FitnessViewModel.Scan.Label -> TotalsDialog(vm, null, label = s.value, gtin = gtin, onDismiss = close)
        is FitnessViewModel.Scan.Found -> TotalsDialog(vm, null, product = s.value, gtin = gtin, onDismiss = close)
        else -> if (typing) TotalsDialog(vm, null, gtin = gtin, onDismiss = close) else FormDialog("Packaged food", close, null, true, {}) {
            if (s == FitnessViewModel.Scan.Working) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { CircularProgressIndicator(Modifier.size(28.dp)); Text("Looking it up…") }
            if (s is FitnessViewModel.Scan.Failed) Text(s.text, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            (s as? FitnessViewModel.Scan.Failed)?.gtin?.let { missing ->
                OutlinedButton(onClick = { vm.lookUpOpenFoodFacts(missing) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Look on Open Food Facts") }
                SmallLabel("A public database kept by volunteers. Your phone contacts openfoodfacts.org directly and sends only the barcode number.")
            }
            if (PlatformBarcodeScanner.available) PrimaryButton("Scan barcode") { PlatformBarcodeScanner.scan { found -> if (found != null) lookUp(found) } }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(code, { code = it.filter(Char::isDigit).take(14) }, label = { Text("Or type the barcode") }, singleLine = true, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number), modifier = Modifier.weight(1f)); Button(onClick = { lookUp(code) }, enabled = PackagedFood.barcode(code) != null) { Text("Find") }
            }
            SmallLabel("Your own saved products work offline. Others are looked up in the USDA database through your AI service, which receives only the number.")
            HorizontalDivider()
            OutlinedButton(onClick = { PlatformPhotoPicker.takePhoto { it?.let(vm::readLabel) } }, enabled = state.diary.foodAnalysisAllowedAt != null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Photograph the nutrition label") }
            SmallLabel(if (state.diary.foodAnalysisAllowedAt == null) "To read labels from a photo, allow photo estimates under Food photo first." else "The photo goes to your AI service and Google Gemini, and is deleted from this phone once it's read.")
            TextButton(onClick = { typing = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Type the label's values") }
        }
    }
}
