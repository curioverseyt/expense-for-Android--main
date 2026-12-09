package com.example.expensetracker

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val smsPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        ExpenseEvents.notifyChanged()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xFF1565C0),
                    secondary = Color(0xFF00897B),
                    background = Color(0xFFF5F7FA),
                    surface = Color.White
                )
            ) {
                ExpenseTrackerApp(smsPermission)
            }
        }
    }
}

private enum class AppTab(val label: String) {
    OVERVIEW("Overview"),
    EXPENSES("Expenses"),
    SETUP("Setup")
}

private enum class TimePeriod(val label: String) {
    TODAY("Today"),
    WEEK("This Week"),
    MONTH("This Month"),
    ALL("All Time")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpenseTrackerApp(smsPermission: ActivityResultLauncher<String>) {
    val context = LocalContext.current
    val db = remember { ExpenseDatabase.get(context) }
    val scope = rememberCoroutineScope()

    var currentTab by remember { mutableStateOf(AppTab.OVERVIEW) }
    var period by remember { mutableStateOf(TimePeriod.MONTH) }
    var selectedCategory by remember { mutableStateOf("All") }
    var onlyNeedsReview by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    var allTransactions by remember { mutableStateOf(emptyList<ExpenseRecord>()) }
    var learnedRules by remember { mutableStateOf(emptyList<MerchantRule>()) }
    var pendingSyncCount by remember { mutableIntStateOf(0) }
    var notifEnabled by remember { mutableStateOf(isNotificationServiceEnabled(context)) }
    var smsGranted by remember { mutableStateOf(isSmsGranted(context)) }

    var editingExpense by remember { mutableStateOf<ExpenseRecord?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }

    fun reloadAll() {
        allTransactions = db.getTransactions(limit = 1000)
        learnedRules = db.getRules()
        pendingSyncCount = db.getPendingSyncCount()
        notifEnabled = isNotificationServiceEnabled(context)
        smsGranted = isSmsGranted(context)
    }

    LaunchedEffect(Unit) {
        reloadAll()
        ExpenseEvents.updates.collect {
            reloadAll()
        }
    }

    val lifecycleOwner = context as? LifecycleOwner
    DisposableEffect(lifecycleOwner) {
        if (lifecycleOwner == null) return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                reloadAll()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val periodStartMs = remember(period) { startOfPeriodMs(period) }
    val periodTransactions = remember(allTransactions, periodStartMs) {
        if (periodStartMs == 0L) allTransactions
        else allTransactions.filter { it.occurredAtMs >= periodStartMs }
    }
    val needsReviewCount = remember(allTransactions) {
        allTransactions.count { it.status == "needs_review" }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Expense Tracker", fontWeight = FontWeight.Bold)
                        Text(
                            if (notifEnabled) "Auto-capture active" else "Tap Setup to enable auto-capture",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (notifEnabled) Color(0xFF1B7A43) else Color(0xFFB45309)
                        )
                    }
                },
                actions = {
                    if (needsReviewCount > 0) {
                        TextButton(onClick = {
                            onlyNeedsReview = true
                            selectedCategory = "All"
                            currentTab = AppTab.EXPENSES
                        }) {
                            Text("$needsReviewCount review", color = Color(0xFFB45309), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddDialog = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = Color.White
            ) {
                Text("+ Add", modifier = Modifier.padding(horizontal = 14.dp), fontWeight = FontWeight.Bold)
            }
        },
        bottomBar = {
            NavigationBar {
                AppTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        icon = {
                            val badge = when (tab) {
                                AppTab.OVERVIEW -> "₹"
                                AppTab.EXPENSES -> if (needsReviewCount > 0) "$needsReviewCount" else "☰"
                                AppTab.SETUP -> if (notifEnabled) "✓" else "!"
                            }
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (currentTab == tab) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                                        else Color.Transparent
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(badge, fontWeight = FontWeight.Bold)
                            }
                        },
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            when (currentTab) {
                AppTab.OVERVIEW -> OverviewTab(
                    transactions = periodTransactions,
                    period = period,
                    onPeriodChange = { period = it },
                    notifEnabled = notifEnabled,
                    needsReviewCount = needsReviewCount,
                    onOpenSetup = { currentTab = AppTab.SETUP },
                    onReviewClick = {
                        onlyNeedsReview = true
                        selectedCategory = "All"
                        currentTab = AppTab.EXPENSES
                    },
                    onCategoryClick = { cat ->
                        selectedCategory = cat
                        onlyNeedsReview = false
                        currentTab = AppTab.EXPENSES
                    },
                    onExpenseClick = { editingExpense = it }
                )

                AppTab.EXPENSES -> ExpensesTab(
                    transactions = allTransactions,
                    selectedCategory = selectedCategory,
                    onCategorySelect = { selectedCategory = it },
                    onlyNeedsReview = onlyNeedsReview,
                    onToggleNeedsReview = { onlyNeedsReview = it },
                    searchQuery = searchQuery,
                    onSearchChange = { searchQuery = it },
                    onExpenseClick = { editingExpense = it }
                )

                AppTab.SETUP -> SetupTab(
                    context = context,
                    notifEnabled = notifEnabled,
                    smsGranted = smsGranted,
                    pendingSyncCount = pendingSyncCount,
                    learnedRules = learnedRules,
                    onRequestSms = { smsPermission.launch(Manifest.permission.RECEIVE_SMS) },
                    onDeleteRule = { pattern -> db.deleteRule(pattern) },
                    onRefreshStatus = { reloadAll() }
                )
            }
        }
    }

    editingExpense?.let { expense ->
        EditExpenseDialog(
            expense = expense,
            onDismiss = { editingExpense = null },
            onSave = { merchant, category, note, saveRule ->
                db.updateTransaction(expense.id, merchant, category, note, status = "confirmed")
                if (saveRule && category != "Other") {
                    val ruleTarget = expense.upiId.ifBlank { merchant }
                    db.upsertRule(ruleTarget, category, applyToPending = true)
                    if (expense.upiId.isNotBlank() && merchant.isNotBlank() && !merchant.equals(expense.upiId, ignoreCase = true)) {
                        db.upsertRule(merchant, category, applyToPending = true)
                    }
                }
                SyncManager.syncAsync(context)
                editingExpense = null
            },
            onDelete = {
                db.markDeleted(expense.id)
                SyncManager.syncAsync(context)
                editingExpense = null
            }
        )
    }

    if (showAddDialog) {
        AddExpenseDialog(
            onDismiss = { showAddDialog = false },
            onSave = { amount, merchant, category, note ->
                db.insertManual(amount, merchant, category, note)
                SyncManager.syncAsync(context)
                showAddDialog = false
            }
        )
    }
}

@Composable
private fun OverviewTab(
    transactions: List<ExpenseRecord>,
    period: TimePeriod,
    onPeriodChange: (TimePeriod) -> Unit,
    notifEnabled: Boolean,
    needsReviewCount: Int,
    onOpenSetup: () -> Unit,
    onReviewClick: () -> Unit,
    onCategoryClick: (String) -> Unit,
    onExpenseClick: (ExpenseRecord) -> Unit
) {
    val totalSpent = remember(transactions) { transactions.sumOf { it.amount } }
    val categoryTotals = remember(transactions) {
        transactions.groupBy { it.category }
            .map { (cat, list) ->
                CategorySummary(
                    category = cat,
                    total = list.sumOf { it.amount },
                    count = list.size
                )
            }
            .sortedByDescending { it.total }
    }
    val topMerchants = remember(transactions) {
        transactions.groupBy { it.merchant.ifBlank { "Expense" } }
            .map { (merchant, list) ->
                MerchantSummary(merchant, list.sumOf { it.amount }, list.size)
            }
            .sortedByDescending { it.total }
            .take(5)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(TimePeriod.entries) { item ->
                    FilterChip(
                        selected = period == item,
                        onClick = { onPeriodChange(item) },
                        label = { Text(item.label) }
                    )
                }
            }
        }

        if (!notifEnabled) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF7ED)),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Enable automatic UPI capture", fontWeight = FontWeight.Bold, color = Color(0xFF9A3412))
                            Text(
                                "Turn on Notification Access so GPay, PhonePe, Paytm & other UPI payments add automatically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF7C2D12)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = onOpenSetup) { Text("Setup") }
                    }
                }
            }
        }

        if (needsReviewCount > 0) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFFEF3C7)),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("$needsReviewCount expenses need a category", fontWeight = FontWeight.Bold, color = Color(0xFF92400E))
                            Text(
                                "Categorize once and future payments to the same merchant/UPI ID auto-classify.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF78350F)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = onReviewClick) { Text("Review") }
                    }
                }
            }
        }

        item {
            ElevatedCard(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().padding(18.dp)) {
                    Text("${period.label} spending", style = MaterialTheme.typography.labelLarge, color = Color(0xFF64748B))
                    Spacer(Modifier.height(6.dp))
                    Text(
                        formatInr(totalSpent),
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(4.dp))
                    val avg = if (transactions.isNotEmpty()) totalSpent / transactions.size else 0.0
                    Text(
                        "${transactions.size} transactions · Avg ${formatInr(avg)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF64748B)
                    )
                }
            }
        }

        item {
            ElevatedCard(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Where you spent it", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (categoryTotals.isEmpty()) {
                        Text(
                            "No expenses in this period yet. Pay with any UPI app or tap + Add.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFF64748B)
                        )
                    } else {
                        categoryTotals.forEach { item ->
                            val pct = if (totalSpent > 0) (item.total / totalSpent).toFloat().coerceIn(0f, 1f) else 0f
                            val color = categoryColor(item.category)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onCategoryClick(item.category) }
                                    .padding(vertical = 4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                                        Text(item.category, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "(${item.count})",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color(0xFF64748B)
                                        )
                                    }
                                    Text(
                                        "${formatInr(item.total)} · ${(pct * 100).toInt()}%",
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                LinearProgressIndicator(
                                    progress = { pct },
                                    modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)),
                                    color = color,
                                    trackColor = color.copy(alpha = 0.14f)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (topMerchants.isNotEmpty()) {
            item {
                ElevatedCard(shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Top merchants", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        topMerchants.forEach { m ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(m.merchant, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${m.count} payment${if (m.count == 1) "" else "s"}", style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B))
                                }
                                Text(formatInr(m.total), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        if (transactions.isNotEmpty()) {
            item {
                Text("Recent activity", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            items(transactions.take(6), key = { it.id }) { tx ->
                ExpenseRowCard(tx, onClick = { onExpenseClick(tx) })
            }
        }

        item { Spacer(Modifier.height(72.dp)) }
    }
}

@Composable
private fun ExpensesTab(
    transactions: List<ExpenseRecord>,
    selectedCategory: String,
    onCategorySelect: (String) -> Unit,
    onlyNeedsReview: Boolean,
    onToggleNeedsReview: (Boolean) -> Unit,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onExpenseClick: (ExpenseRecord) -> Unit
) {
    val filtered = remember(transactions, selectedCategory, onlyNeedsReview, searchQuery) {
        transactions.filter { tx ->
            val catOk = selectedCategory == "All" || tx.category == selectedCategory
            val statusOk = !onlyNeedsReview || tx.status == "needs_review"
            val q = searchQuery.trim()
            val queryOk = q.isBlank() ||
                tx.merchant.contains(q, ignoreCase = true) ||
                tx.category.contains(q, ignoreCase = true) ||
                tx.upiId.contains(q, ignoreCase = true) ||
                tx.appName.contains(q, ignoreCase = true) ||
                tx.note.contains(q, ignoreCase = true)
            catOk && statusOk && queryOk
        }
    }

    Column(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                label = { Text("Search merchant, UPI ID, category") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = onlyNeedsReview,
                        onClick = { onToggleNeedsReview(!onlyNeedsReview) },
                        label = { Text("Needs Review") }
                    )
                }
                item {
                    FilterChip(
                        selected = selectedCategory == "All",
                        onClick = { onCategorySelect("All") },
                        label = { Text("All") }
                    )
                }
                items(CategoryClassifier.CATEGORIES) { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { onCategorySelect(cat) },
                        label = { Text(cat) }
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (filtered.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                        Text("No matching expenses", color = Color(0xFF64748B))
                    }
                }
            } else {
                items(filtered, key = { it.id }) { tx ->
                    ExpenseRowCard(tx, onClick = { onExpenseClick(tx) })
                }
            }
        }
    }
}

@Composable
private fun ExpenseRowCard(tx: ExpenseRecord, onClick: () -> Unit) {
    val catColor = categoryColor(tx.category)
    ElevatedCard(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(catColor.copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(tx.category, color = catColor, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                    if (tx.status == "needs_review") {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFFFEF3C7))
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        ) {
                            Text("Review", color = Color(0xFF92400E), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Text(
                    tx.merchant.ifBlank { "Expense" },
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val metaParts = listOf(
                    tx.appName.ifBlank { tx.source },
                    tx.paymentMethod,
                    formatDate(tx.occurredAtMs)
                ).filter { it.isNotBlank() }
                Text(
                    metaParts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF64748B),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (tx.upiId.isNotBlank()) {
                    Text(tx.upiId, style = MaterialTheme.typography.labelSmall, color = Color(0xFF94A3B8))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    formatInr(tx.amount),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                if (!tx.synced) {
                    Text("Local", style = MaterialTheme.typography.labelSmall, color = Color(0xFF94A3B8))
                }
            }
        }
    }
}

@Composable
private fun SetupTab(
    context: Context,
    notifEnabled: Boolean,
    smsGranted: Boolean,
    pendingSyncCount: Int,
    learnedRules: List<MerchantRule>,
    onRequestSms: () -> Unit,
    onDeleteRule: (String) -> Unit,
    onRefreshStatus: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("expense", Context.MODE_PRIVATE) }
    var token by remember { mutableStateOf(prefs.getString("access_token", null)) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var authBusy by remember { mutableStateOf(false) }
    var syncStatus by remember { mutableStateOf("") }

    var testText by remember { mutableStateOf("Paid ₹250 to Swiggy via Google Pay") }
    var testResult by remember { mutableStateOf("") }

    val supabaseConfigured = remember { SyncManager.isConfigured(context) }

    suspend fun requestAuth(signUp: Boolean): Pair<String?, String> = withContext(Dispatchers.IO) {
        try {
            val url = context.getString(R.string.supabase_url).trimEnd('/')
            val key = context.getString(R.string.supabase_anon_key)
            val endpoint = if (signUp) "$url/auth/v1/signup" else "$url/auth/v1/token?grant_type=password"
            val c = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("apikey", key)
                setRequestProperty("Content-Type", "application/json")
            }
            c.outputStream.use { it.write(JSONObject().put("email", email.trim()).put("password", password).toString().toByteArray()) }
            val stream = if (c.responseCode in 200..299) c.inputStream else c.errorStream
            val text = stream.bufferedReader().readText()
            c.disconnect()
            val obj = JSONObject(text)
            if (obj.has("access_token")) {
                prefs.edit().putString("refresh_token", obj.optString("refresh_token", "")).apply()
                obj.getString("access_token") to (if (signUp) "Account created" else "Signed in")
            } else {
                null to obj.optString("msg", obj.optString("message", text.take(180)))
            }
        } catch (e: Exception) {
            null to (e.message ?: "Network error")
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 88.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            ElevatedCard(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Automatic Capture Permissions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Captures GPay, PhonePe, Paytm, BHIM, Amazon Pay, CRED, WhatsApp Pay, Jupiter, Fi, Slice, Navi & Bank SMS alerts automatically on-device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF64748B)
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Notification Access", fontWeight = FontWeight.SemiBold)
                            Text(if (notifEnabled) "Enabled" else "Required for UPI apps", style = MaterialTheme.typography.bodySmall, color = if (notifEnabled) Color(0xFF1B7A43) else Color(0xFFB45309))
                        }
                        Button(onClick = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) {
                            Text(if (notifEnabled) "Manage" else "Enable")
                        }
                    }
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Bank SMS Capture", fontWeight = FontWeight.SemiBold)
                            Text(if (smsGranted) "Enabled (auto-deduplicated)" else "Recommended fallback", style = MaterialTheme.typography.bodySmall, color = if (smsGranted) Color(0xFF1B7A43) else Color(0xFF64748B))
                        }
                        OutlinedButton(onClick = onRequestSms) {
                            Text(if (smsGranted) "Granted" else "Grant")
                        }
                    }
                }
            }
        }

        item {
            ElevatedCard(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Test Payment Parser & Classifier", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "GPay ₹250" to "Paid ₹250 to Swiggy via Google Pay",
                            "PhonePe ₹1,450" to "Paid ₹1,450.00 to IndianOil Petrol Pump via UPI",
                            "HDFC SMS" to "Amt Sent Rs.499.00 from HDFC Bank A/C *1234 to VPA zomato@icici on 08-12-26",
                            "Unknown UPI" to "Paid ₹320 to ramesh@okaxis via Paytm"
                        ).forEach { (label, sample) ->
                            AssistChip(onClick = { testText = sample }, label = { Text(label) })
                        }
                    }
                    OutlinedTextField(
                        value = testText,
                        onValueChange = { testText = it },
                        label = { Text("Sample notification or SMS text") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            val outcome = Capture.captureAndStore(
                                context = context,
                                text = testText,
                                source = "notification",
                                packageName = "com.google.android.apps.nbu.paisa.user"
                            )
                            testResult = when (outcome) {
                                is CaptureOutcome.Saved ->
                                    if (outcome.merged) "Merged into existing ${formatInr(outcome.amount)} expense (${outcome.category})"
                                    else "Saved ${formatInr(outcome.amount)} · ${outcome.merchant} -> ${outcome.category}"
                                CaptureOutcome.Duplicate -> "Ignored duplicate notification"
                                CaptureOutcome.Ignored -> "Ignored (not recognized as a debit expense)"
                            }
                            onRefreshStatus()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Simulate Payment Capture")
                    }
                    if (testResult.isNotBlank()) {
                        Text(testResult, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        item {
            ElevatedCard(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Learned Merchant Rules (${learnedRules.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (learnedRules.isEmpty()) {
                        Text(
                            "No custom rules yet. Tap any expense to assign a category and remember it automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF64748B)
                        )
                    } else {
                        learnedRules.forEach { rule ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(rule.pattern, fontWeight = FontWeight.Medium)
                                    Text("→ ${rule.category}", style = MaterialTheme.typography.bodySmall, color = categoryColor(rule.category))
                                }
                                TextButton(onClick = { onDeleteRule(rule.pattern) }) {
                                    Text("Remove", color = Color(0xFFB91C1C))
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            ElevatedCard(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Cloud Sync (Optional Supabase)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (!supabaseConfigured) {
                        Text(
                            "Local-only mode active. To enable cloud & web dashboard sync, set supabase_url and supabase_anon_key in res/values/strings.xml.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF64748B)
                        )
                    } else if (token == null) {
                        Text("Sign in to sync your local expenses with the web dashboard ($pendingSyncCount pending).", style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B))
                        OutlinedTextField(email, { email = it }, label = { Text("Email") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(password, { password = it }, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), singleLine = true)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !authBusy,
                                onClick = {
                                    scope.launch {
                                        authBusy = true
                                        val (t, msg) = requestAuth(false)
                                        if (t != null) {
                                            prefs.edit().putString("access_token", t).apply()
                                            token = t
                                            SyncManager.syncAsync(context)
                                        }
                                        syncStatus = msg
                                        authBusy = false
                                    }
                                }
                            ) { Text("Sign in") }
                            OutlinedButton(
                                enabled = !authBusy,
                                onClick = {
                                    scope.launch {
                                        authBusy = true
                                        val (t, msg) = requestAuth(true)
                                        if (t != null) {
                                            prefs.edit().putString("access_token", t).apply()
                                            token = t
                                            SyncManager.syncAsync(context)
                                        }
                                        syncStatus = msg
                                        authBusy = false
                                    }
                                }
                            ) { Text("Sign up") }
                        }
                    } else {
                        Text("Signed in · $pendingSyncCount pending upload", style = MaterialTheme.typography.bodySmall, color = Color(0xFF1B7A43))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !authBusy,
                                onClick = {
                                    scope.launch {
                                        authBusy = true
                                        val res = withContext(Dispatchers.IO) { SyncManager.syncBlocking(context, pullRemote = true) }
                                        syncStatus = res.error ?: "Synced: ${res.pushed} pushed, ${res.pulled} fetched"
                                        onRefreshStatus()
                                        authBusy = false
                                    }
                                }
                            ) { Text("Sync now") }
                            OutlinedButton(onClick = {
                                prefs.edit().remove("access_token").remove("refresh_token").apply()
                                token = null
                                syncStatus = "Signed out"
                            }) { Text("Sign out") }
                        }
                    }
                    if (syncStatus.isNotBlank()) {
                        Text(syncStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun EditExpenseDialog(
    expense: ExpenseRecord,
    onDismiss: () -> Unit,
    onSave: (merchant: String, category: String, note: String, saveRule: Boolean) -> Unit,
    onDelete: () -> Unit
) {
    var merchant by remember { mutableStateOf(expense.merchant) }
    var category by remember { mutableStateOf(expense.category) }
    var note by remember { mutableStateOf(expense.note) }
    var saveRule by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Categorize ${formatInr(expense.amount)}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = merchant,
                    onValueChange = { merchant = it },
                    label = { Text("Merchant / Paid to") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Category", style = MaterialTheme.typography.labelLarge)
                CategoryChipGrid(
                    selected = category,
                    onSelect = { category = it }
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Note") },
                    modifier = Modifier.fillMaxWidth()
                )
                val ruleLabel = expense.upiId.ifBlank { merchant.trim() }
                if (ruleLabel.isNotBlank() && category != "Other") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { saveRule = !saveRule }
                    ) {
                        Checkbox(checked = saveRule, onCheckedChange = { saveRule = it })
                        Text(
                            "Always categorize \"$ruleLabel\" as $category",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                if (expense.rawText.isNotBlank()) {
                    Text(
                        "Captured alert: ${expense.rawText}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF64748B)
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(merchant, category, note, saveRule) }) {
                Text("Save")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onDelete) { Text("Delete", color = Color(0xFFB91C1C)) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

@Composable
private fun AddExpenseDialog(
    onDismiss: () -> Unit,
    onSave: (amount: Double, merchant: String, category: String, note: String) -> Unit
) {
    var amount by remember { mutableStateOf("") }
    var merchant by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Other") }
    var note by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf("") }

    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            val match = Regex("(?i)(?:spent|paid|bought|for)\\s*(?:rupees?\\s*|rs\\.?\\s*|₹\\s*)?([0-9,]+(?:\\.[0-9]{1,2})?)").find(spoken)
            if (match != null) {
                amount = match.groupValues[1].replace(",", "")
                val cleaned = spoken.replace(match.value, "").replace(Regex("(?i)\\b(on|for|at)\\b"), "").trim()
                merchant = cleaned.ifBlank { "Voice expense" }
                category = CategoryClassifier.suggestForManualInput(spoken)
                errorMsg = ""
            } else {
                errorMsg = "Try saying: spent 500 on mutton"
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Cash / Manual Expense") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                            putExtra(RecognizerIntent.EXTRA_PROMPT, "Say: spent 500 on mutton")
                        }
                        try {
                            voiceLauncher.launch(intent)
                        } catch (_: Exception) {
                            errorMsg = "Speech recognition not available on this device"
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Speak expense (e.g. spent 500 on mutton)")
                }
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it },
                    label = { Text("Amount (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = merchant,
                    onValueChange = {
                        merchant = it
                        val suggested = CategoryClassifier.suggestForManualInput(it)
                        if (suggested != "Other") category = suggested
                    },
                    label = { Text("Where did you spend?") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Category", style = MaterialTheme.typography.labelLarge)
                CategoryChipGrid(selected = category, onSelect = { category = it })
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Note (optional)") },
                    modifier = Modifier.fillMaxWidth()
                )
                if (errorMsg.isNotBlank()) {
                    Text(errorMsg, color = Color(0xFFB91C1C), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val amt = amount.toDoubleOrNull()
                if (amt == null || amt <= 0.0) {
                    errorMsg = "Enter a valid amount"
                } else {
                    onSave(amt, merchant.ifBlank { "Cash expense" }, category, note)
                }
            }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryChipGrid(selected: String, onSelect: (String) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        CategoryClassifier.CATEGORIES.forEach { cat ->
            FilterChip(
                selected = selected == cat,
                onClick = { onSelect(cat) },
                label = { Text(cat, style = MaterialTheme.typography.labelSmall) }
            )
        }
    }
}

private data class CategorySummary(val category: String, val total: Double, val count: Int)
private data class MerchantSummary(val merchant: String, val total: Double, val count: Int)

private fun categoryColor(category: String): Color = when (category) {
    "Food & Groceries" -> Color(0xFF16A34A)
    "Dining" -> Color(0xFFEA580C)
    "Transport" -> Color(0xFF2563EB)
    "Fuel" -> Color(0xFFDC2626)
    "Shopping" -> Color(0xFF9333EA)
    "Bills" -> Color(0xFF0891B2)
    "Medical" -> Color(0xFFE11D48)
    "Entertainment" -> Color(0xFFD97706)
    "Transfers" -> Color(0xFF4F46E5)
    else -> Color(0xFF64748B)
}

private fun formatInr(amount: Double): String {
    val fmt = NumberFormat.getCurrencyInstance(Locale("en", "IN"))
    fmt.maximumFractionDigits = if (amount % 1.0 == 0.0) 0 else 2
    return fmt.format(amount)
}

private fun formatDate(ms: Long): String {
    return SimpleDateFormat("dd MMM, h:mm a", Locale.getDefault()).format(Date(ms))
}

private fun startOfPeriodMs(period: TimePeriod): Long {
    if (period == TimePeriod.ALL) return 0L
    val cal = Calendar.getInstance()
    cal.set(Calendar.HOUR_OF_DAY, 0)
    cal.set(Calendar.MINUTE, 0)
    cal.set(Calendar.SECOND, 0)
    cal.set(Calendar.MILLISECOND, 0)
    when (period) {
        TimePeriod.TODAY -> Unit
        TimePeriod.WEEK -> cal.set(Calendar.DAY_OF_WEEK, cal.firstDayOfWeek)
        TimePeriod.MONTH -> cal.set(Calendar.DAY_OF_MONTH, 1)
        TimePeriod.ALL -> return 0L
    }
    return cal.timeInMillis
}

private fun isNotificationServiceEnabled(context: Context): Boolean {
    val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
    return enabled.contains(context.packageName)
}

private fun isSmsGranted(context: Context): Boolean {
    return context.checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
}
