package com.example.expensetracker

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
import java.util.TimeZone

private val MintPrimary = Color(0xFF12C48B)
private val MintDark = Color(0xFF0EA976)
private val CoralExpense = Color(0xFFF15B5B)
private val AmberReview = Color(0xFFD97706)
private val DeepSlate = Color(0xFF111C2E)

class MainActivity : ComponentActivity() {
    private val smsPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        ExpenseEvents.notifyChanged()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("expense", Context.MODE_PRIVATE)
        val openAddOnLaunch = intent?.getBooleanExtra("open_add_expense", false) == true
        setContent {
            var darkTheme by remember { mutableStateOf(prefs.getBoolean("dark_theme", false)) }
            val scheme = if (darkTheme) {
                darkColorScheme(
                    primary = MintPrimary,
                    secondary = Color(0xFF38BDF8),
                    background = Color(0xFF0B1120),
                    surface = Color(0xFF11192C),
                    surfaceVariant = Color(0xFF1A243B),
                    onPrimary = Color.White,
                    onBackground = Color(0xFFF1F5F9),
                    onSurface = Color(0xFFF1F5F9)
                )
            } else {
                lightColorScheme(
                    primary = MintPrimary,
                    secondary = Color(0xFF0EA5E9),
                    background = Color(0xFFF6F8FB),
                    surface = Color.White,
                    surfaceVariant = Color(0xFFF1F5F9),
                    onPrimary = Color.White,
                    onBackground = Color(0xFF0F172A),
                    onSurface = Color(0xFF0F172A)
                )
            }
            MaterialTheme(colorScheme = scheme) {
                ExpenseTrackerApp(
                    smsPermission = smsPermission,
                    darkTheme = darkTheme,
                    openAddInitially = openAddOnLaunch,
                    onToggleTheme = {
                        darkTheme = !darkTheme
                        prefs.edit().putBoolean("dark_theme", darkTheme).apply()
                    }
                )
            }
        }
    }
}

private enum class AppTab(val label: String) {
    OVERVIEW("Overview"),
    TIMELINE("Timeline"),
    STORAGE("Storage"),
    SETUP("Setup")
}

private enum class TimePeriod(val label: String) {
    TODAY("Today"),
    WEEK("Week"),
    MONTH("Month"),
    ALL("All")
}

private enum class WalletBucket(val title: String, val subtitle: String) {
    ALL("All Wallets", "Combined spending"),
    UPI("UPI & Apps", "GPay · PhonePe · Paytm"),
    BANK("Cards & Bank", "Credit · Debit · Bank"),
    CASH("Cash & Manual", "Voice & manual")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpenseTrackerApp(
    smsPermission: ActivityResultLauncher<String>,
    darkTheme: Boolean,
    openAddInitially: Boolean = false,
    onToggleTheme: () -> Unit
) {
    val context = LocalContext.current
    val db = remember { ExpenseDatabase.get(context) }

    var currentTab by remember { mutableStateOf(AppTab.OVERVIEW) }
    var period by remember { mutableStateOf(TimePeriod.MONTH) }
    var wallet by remember { mutableStateOf(WalletBucket.ALL) }
    var selectedCategory by remember { mutableStateOf("All") }
    var selectedMethod by remember { mutableStateOf("All") }
    var selectedApp by remember { mutableStateOf("All") }
    var showTrashInTimeline by remember { mutableStateOf(false) }
    var onlyNeedsReview by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    var allTransactions by remember { mutableStateOf(emptyList<ExpenseRecord>()) }
    var trashedTransactions by remember { mutableStateOf(emptyList<ExpenseRecord>()) }
    var learnedRules by remember { mutableStateOf(emptyList<MerchantRule>()) }
    var captureLogs by remember { mutableStateOf(emptyList<CaptureLogEntry>()) }
    var localStats by remember { mutableStateOf(LocalStorageStats(0L, 0, 0, 0, 0, 0)) }
    var pendingSyncCount by remember { mutableIntStateOf(0) }
    var notifEnabled by remember { mutableStateOf(isNotificationServiceEnabled(context)) }
    var smsGranted by remember { mutableStateOf(isSmsGranted(context)) }
    var batteryUnrestricted by remember { mutableStateOf(isBatteryUnrestricted(context)) }

    var editingExpense by remember { mutableStateOf<ExpenseRecord?>(null) }
    var showAddDialog by remember { mutableStateOf(openAddInitially) }

    fun reloadAll() {
        allTransactions = db.getTransactions(limit = 1000)
        trashedTransactions = db.getTrashedTransactions()
        learnedRules = db.getRules()
        captureLogs = db.getCaptureLogs(limit = 15)
        localStats = db.getLocalStorageStats(context)
        pendingSyncCount = localStats.pendingSyncCount
        notifEnabled = isNotificationServiceEnabled(context)
        smsGranted = isSmsGranted(context)
        batteryUnrestricted = isBatteryUnrestricted(context)
        if (notifEnabled) {
            try {
                NotificationListenerService.requestRebind(
                    ComponentName(context, PaymentNotificationListener::class.java)
                )
            } catch (_: Exception) {
            }
        }
    }

    LaunchedEffect(Unit) {
        reloadAll()
        ExpenseEvents.updates.collect { reloadAll() }
    }

    val lifecycleOwner = context as? LifecycleOwner
    DisposableEffect(lifecycleOwner) {
        if (lifecycleOwner == null) return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) reloadAll()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val periodStartMs = remember(period) { startOfPeriodMs(period) }
    val periodTransactions = remember(allTransactions, periodStartMs) {
        if (periodStartMs == 0L) allTransactions
        else allTransactions.filter { it.occurredAtMs >= periodStartMs }
    }
    val walletTransactions = remember(periodTransactions, wallet) {
        if (wallet == WalletBucket.ALL) periodTransactions
        else periodTransactions.filter { bucketFor(it) == wallet }
    }
    val needsReviewCount = remember(allTransactions) {
        allTransactions.count { it.status == "needs_review" }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Image(
                            painter = painterResource(id = R.drawable.brand_logo_full),
                            contentDescription = "Expense Tracker Logo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                        Column {
                            Text("Expense Tracker", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                            Text(
                                if (notifEnabled) "Auto-tracking active" else "Tap Setup to turn on auto-tracking",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (notifEnabled) MintDark else AmberReview
                            )
                        }
                    }
                },
                actions = {
                    if (needsReviewCount > 0) {
                        Surface(
                            color = Color(0xFFFEF3C7),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier
                                .padding(end = 6.dp)
                                .clickable {
                                    onlyNeedsReview = true
                                    selectedCategory = "All"
                                    currentTab = AppTab.TIMELINE
                                }
                        ) {
                            Text(
                                "$needsReviewCount to check",
                                color = Color(0xFF92400E),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                    TextButton(onClick = onToggleTheme) {
                        Text(if (darkTheme) "Light" else "Dark", fontWeight = FontWeight.SemiBold)
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddDialog = true },
                containerColor = MintPrimary,
                contentColor = Color.White,
                shape = RoundedCornerShape(18.dp)
            ) {
                Text("+ Add", modifier = Modifier.padding(horizontal = 16.dp), fontWeight = FontWeight.Bold)
            }
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                AppTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MintPrimary,
                            selectedTextColor = MintPrimary,
                            indicatorColor = MintPrimary.copy(alpha = 0.14f)
                        ),
                        icon = {
                            val badge = when (tab) {
                                AppTab.OVERVIEW -> "◔"
                                AppTab.TIMELINE -> if (needsReviewCount > 0) "$needsReviewCount" else "☰"
                                AppTab.STORAGE -> "⛁"
                                AppTab.SETUP -> if (notifEnabled) "✓" else "!"
                            }
                            Text(badge, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        },
                        label = { Text(tab.label, fontWeight = FontWeight.SemiBold) }
                    )
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            when (currentTab) {
                AppTab.OVERVIEW -> OverviewTab(
                    periodTransactions = periodTransactions,
                    walletTransactions = walletTransactions,
                    period = period,
                    onPeriodChange = { period = it },
                    wallet = wallet,
                    onWalletChange = { wallet = it },
                    notifEnabled = notifEnabled,
                    needsReviewCount = needsReviewCount,
                    onOpenSetup = { currentTab = AppTab.SETUP },
                    onReviewClick = {
                        onlyNeedsReview = true
                        selectedCategory = "All"
                        currentTab = AppTab.TIMELINE
                    },
                    onCategoryClick = { cat ->
                        selectedCategory = cat
                        onlyNeedsReview = false
                        showTrashInTimeline = false
                        currentTab = AppTab.TIMELINE
                    },
                    onAppClick = { app ->
                        selectedApp = app
                        onlyNeedsReview = false
                        showTrashInTimeline = false
                        currentTab = AppTab.TIMELINE
                    },
                    onExpenseClick = { editingExpense = it }
                )

                AppTab.TIMELINE -> TimelineTab(
                    transactions = walletTransactions,
                    trashedTransactions = trashedTransactions,
                    selectedCategory = selectedCategory,
                    onCategorySelect = { selectedCategory = it },
                    selectedMethod = selectedMethod,
                    onMethodSelect = { selectedMethod = it },
                    selectedApp = selectedApp,
                    onAppSelect = { selectedApp = it },
                    showTrash = showTrashInTimeline,
                    onToggleTrash = { showTrashInTimeline = it },
                    onlyNeedsReview = onlyNeedsReview,
                    onToggleNeedsReview = { onlyNeedsReview = it },
                    searchQuery = searchQuery,
                    onSearchChange = { searchQuery = it },
                    onExpenseClick = { editingExpense = it },
                    onRestoreTrash = { id ->
                        db.restoreFromTrash(id)
                        SyncManager.syncAsync(context)
                    },
                    onDeleteForever = { id ->
                        db.markDeleted(id)
                        SyncManager.syncAsync(context)
                    },
                    onEmptyTrash = {
                        db.emptyTrash()
                        SyncManager.syncAsync(context)
                    }
                )

                AppTab.STORAGE -> StorageTab(
                    context = context,
                    db = db,
                    localStats = localStats,
                    onOpenTrash = {
                        showTrashInTimeline = true
                        currentTab = AppTab.TIMELINE
                    }
                )

                AppTab.SETUP -> SetupTab(
                    context = context,
                    notifEnabled = notifEnabled,
                    smsGranted = smsGranted,
                    batteryUnrestricted = batteryUnrestricted,
                    pendingSyncCount = pendingSyncCount,
                    learnedRules = learnedRules,
                    captureLogs = captureLogs,
                    onRequestSms = { smsPermission.launch(Manifest.permission.RECEIVE_SMS) },
                    onDeleteRule = { pattern -> db.deleteRule(pattern) },
                    onClearLogs = { db.clearCaptureLogs() },
                    onRefreshStatus = { reloadAll() }
                )
            }
        }
    }

    editingExpense?.let { expense ->
        EditExpenseDialog(
            expense = expense,
            onDismiss = { editingExpense = null },
            onSave = { amount, merchant, category, note, occurredAtMs, saveRule ->
                db.updateTransaction(
                    id = expense.id,
                    amount = amount,
                    merchant = merchant,
                    category = category,
                    note = note,
                    occurredAtMs = occurredAtMs,
                    status = "confirmed"
                )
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
                db.moveToTrash(expense.id)
                SyncManager.syncAsync(context)
                editingExpense = null
            }
        )
    }

    if (showAddDialog) {
        val recentMerchants = remember(allTransactions) {
            allTransactions.map { it.merchant.trim() }
                .filter { it.isNotBlank() && it != "Expense" && it != "Cash expense" }
                .distinct()
                .take(6)
        }
        AddExpenseDialog(
            recentMerchants = recentMerchants,
            onDismiss = { showAddDialog = false },
            onSave = { amount, merchant, category, note, method, occurredAtMs ->
                db.insertManual(
                    amount = amount,
                    merchant = merchant,
                    category = category,
                    note = note,
                    source = if (method == "Cash") "cash" else "manual",
                    paymentMethod = method,
                    occurredAtMs = occurredAtMs
                )
                SyncManager.syncAsync(context)
                showAddDialog = false
            }
        )
    }
}

@Composable
private fun OverviewTab(
    periodTransactions: List<ExpenseRecord>,
    walletTransactions: List<ExpenseRecord>,
    period: TimePeriod,
    onPeriodChange: (TimePeriod) -> Unit,
    wallet: WalletBucket,
    onWalletChange: (WalletBucket) -> Unit,
    notifEnabled: Boolean,
    needsReviewCount: Int,
    onOpenSetup: () -> Unit,
    onReviewClick: () -> Unit,
    onCategoryClick: (String) -> Unit,
    onAppClick: (String) -> Unit,
    onExpenseClick: (ExpenseRecord) -> Unit
) {
    val totalSpent = remember(walletTransactions) { walletTransactions.sumOf { it.amount } }
    val categoryTotals = remember(walletTransactions) {
        walletTransactions.groupBy { it.category }
            .map { (cat, list) ->
                CategorySummary(cat, list.sumOf { it.amount }, list.size)
            }
            .sortedByDescending { it.total }
    }
    val appTotals = remember(walletTransactions) {
        walletTransactions.groupBy { it.appName.ifBlank { it.source } }
            .map { (app, list) ->
                AppSummary(app, list.sumOf { it.amount }, list.size, list.first().paymentMethod)
            }
            .sortedByDescending { it.total }
    }
    val topMerchants = remember(walletTransactions) {
        walletTransactions.groupBy { it.merchant.ifBlank { "Expense" } }
            .map { (merchant, list) ->
                MerchantSummary(merchant, list.sumOf { it.amount }, list.size, list.first().category)
            }
            .sortedByDescending { it.total }
            .take(5)
    }
    val dailyBars = remember(walletTransactions) { buildLast7Days(walletTransactions) }
    var selectedDayBarKey by remember { mutableStateOf<String?>(null) }
    val selectedDayTransactions = remember(walletTransactions, selectedDayBarKey) {
        val key = selectedDayBarKey ?: return@remember emptyList()
        val fmt = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
        walletTransactions.filter { fmt.format(Date(it.occurredAtMs)) == key }
    }
    val recentGrouped = remember(walletTransactions) {
        val recent = walletTransactions.take(10)
        val map = linkedMapOf<String, MutableList<ExpenseRecord>>()
        val fmt = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
        for (tx in recent) {
            map.getOrPut(fmt.format(Date(tx.occurredAtMs))) { mutableListOf() }.add(tx)
        }
        map.values.map { list ->
            DayGroup(
                label = formatDayHeading(list.first().occurredAtMs),
                total = list.sumOf { it.amount },
                items = list
            )
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Segmented Period Selector
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TimePeriod.entries.forEach { item ->
                    val selected = period == item
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (selected) MaterialTheme.colorScheme.surface else Color.Transparent)
                            .clickable { onPeriodChange(item) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            item.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) MintPrimary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                        )
                    }
                }
            }
        }

        // Spendee-style Horizontal Wallet Cards
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(WalletBucket.entries) { bucket ->
                    val bucketTxns = if (bucket == WalletBucket.ALL) periodTransactions
                    else periodTransactions.filter { bucketFor(it) == bucket }
                    val sum = bucketTxns.sumOf { it.amount }
                    val isHero = bucket == WalletBucket.ALL
                    val isSelected = wallet == bucket

                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = if (isHero) DeepSlate else MaterialTheme.colorScheme.surface,
                        shadowElevation = 3.dp,
                        modifier = Modifier
                            .width(190.dp)
                            .border(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) MintPrimary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                                shape = RoundedCornerShape(20.dp)
                            )
                            .clickable { onWalletChange(bucket) }
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    bucket.title,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isHero) Color(0xFFCBD5E1) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                                )
                                Text(
                                    "${bucketTxns.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isHero) MintPrimary else MintDark
                                )
                            }
                            Text(
                                formatInr(sum),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (isHero) Color.White else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                bucket.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isHero) Color(0xFF94A3B8) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        if (!notifEnabled) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF7ED)),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Turn on automatic tracking", fontWeight = FontWeight.Bold, color = Color(0xFF9A3412))
                            Text(
                                "Allow payment alerts so GPay, PhonePe & Paytm expenses save on their own.",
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
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("$needsReviewCount expenses need a quick check", fontWeight = FontWeight.Bold, color = Color(0xFF92400E))
                            Text(
                                "Pick a category once and we'll remember that shop automatically next time.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF78350F)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = onReviewClick) { Text("Check") }
                    }
                }
            }
        }

        // Donut Chart + Category Breakdown Card
        item {
            ElevatedCard(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text("Spending by Category", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                            Text("${wallet.title} · ${period.label}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                        }
                    }

                    if (categoryTotals.isEmpty()) {
                        Text(
                            "No expenses in this period yet. Pay with any UPI app or tap + Add.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    } else {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(190.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            val trackColor = MaterialTheme.colorScheme.surfaceVariant
                            Canvas(modifier = Modifier.size(172.dp)) {
                                val strokeWidth = 26.dp.toPx()
                                val inset = strokeWidth / 2f
                                val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
                                drawArc(
                                    color = trackColor,
                                    startAngle = 0f,
                                    sweepAngle = 360f,
                                    useCenter = false,
                                    topLeft = Offset(inset, inset),
                                    size = arcSize,
                                    style = Stroke(width = strokeWidth)
                                )
                                var startAngle = -90f
                                categoryTotals.forEach { item ->
                                    val sweep = if (totalSpent > 0) ((item.total / totalSpent) * 360.0).toFloat() else 0f
                                    if (sweep > 0.5f) {
                                        drawArc(
                                            color = categoryColor(item.category),
                                            startAngle = startAngle,
                                            sweepAngle = (sweep - 2f).coerceAtLeast(1f),
                                            useCenter = false,
                                            topLeft = Offset(inset, inset),
                                            size = arcSize,
                                            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                                        )
                                    }
                                    startAngle += sweep
                                }
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("TOTAL SPENT", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f), fontWeight = FontWeight.Bold)
                                Text(formatInr(totalSpent), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                                Text("${walletTransactions.size} txns", style = MaterialTheme.typography.labelSmall, color = MintPrimary, fontWeight = FontWeight.Bold)
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            categoryTotals.forEach { item ->
                                val pct = if (totalSpent > 0) ((item.total / totalSpent) * 100).toInt() else 0
                                val color = categoryColor(item.category)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                                        .clickable { onCategoryClick(item.category) }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                                        CategoryBadge(item.category)
                                        Column {
                                            Text(item.category, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                                            Text("${item.count} payment${if (item.count == 1) "" else "s"}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                                        }
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(formatInr(item.total), fontWeight = FontWeight.ExtraBold, color = color)
                                        Text("$pct%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Last 7 Days Clickable Rhythm Card
        item {
            ElevatedCard(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text("Last 7 Days", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                            Text("Tap any day bar to see its transactions", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                        }
                        if (selectedDayBarKey != null) {
                            TextButton(onClick = { selectedDayBarKey = null }) { Text("Clear") }
                        }
                    }
                    val maxBar = dailyBars.maxOfOrNull { it.total }?.coerceAtLeast(1.0) ?: 1.0
                    Row(
                        modifier = Modifier.fillMaxWidth().height(128.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        dailyBars.forEach { bar ->
                            val frac = (bar.total / maxBar).toFloat().coerceIn(0.08f, 1f)
                            val isSelected = selectedDayBarKey == bar.dayKey
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isSelected) MintPrimary.copy(alpha = 0.12f) else Color.Transparent)
                                    .clickable {
                                        selectedDayBarKey = if (isSelected) null else bar.dayKey
                                    }
                                    .padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Bottom
                            ) {
                                if (bar.total > 0) {
                                    Text(
                                        compactInr(bar.total),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 9.sp,
                                        color = if (isSelected) MintDark else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Box(
                                    modifier = Modifier
                                        .width(20.dp)
                                        .fillMaxHeight(frac * 0.64f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            when {
                                                isSelected -> Color(0xFF0EA5E9)
                                                bar.total > 0 -> MintPrimary
                                                else -> MaterialTheme.colorScheme.surfaceVariant
                                            }
                                        )
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    bar.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Medium,
                                    color = if (isSelected) MintPrimary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                                )
                            }
                        }
                    }

                    if (selectedDayBarKey != null) {
                        val chosenBar = dailyBars.firstOrNull { it.dayKey == selectedDayBarKey }
                        HorizontalDivider()
                        Text(
                            "${chosenBar?.dateLabel ?: "Selected day"} · ${selectedDayTransactions.size} txn(s)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        if (selectedDayTransactions.isEmpty()) {
                            Text("No transactions on this day.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                selectedDayTransactions.forEach { tx ->
                                    ExpenseRowCard(tx, onClick = { onExpenseClick(tx) })
                                }
                            }
                        }
                    }
                }
            }
        }

        // Payment Apps & Cards Breakdown
        if (appTotals.isNotEmpty()) {
            item {
                ElevatedCard(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Spending by App / Card", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                        appTotals.take(6).forEach { app ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                    .clickable { onAppClick(app.appName) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(app.appName, fontWeight = FontWeight.Bold)
                                    Text("${app.count} payment${if (app.count == 1) "" else "s"} · ${app.paymentMethod}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                                }
                                Text("-${formatInr(app.total)}", fontWeight = FontWeight.ExtraBold, color = CoralExpense)
                            }
                        }
                    }
                }
            }
        }

        // Top Merchants Card
        if (topMerchants.isNotEmpty()) {
            item {
                ElevatedCard(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Top Merchants", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                        topMerchants.forEach { m ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                                    CategoryBadge(m.category)
                                    Column {
                                        Text(m.merchant, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${m.count} payment${if (m.count == 1) "" else "s"} · ${m.category}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                                    }
                                }
                                Text("-${formatInr(m.total)}", fontWeight = FontWeight.ExtraBold, color = CoralExpense)
                            }
                        }
                    }
                }
            }
        }

        if (recentGrouped.isNotEmpty()) {
            item {
                Text("Recent Activity", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
            }
            items(recentGrouped, key = { "recent_${it.label}" }) { group ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(group.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                        Text("-${formatInr(group.total)}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold)
                    }
                    group.items.forEach { tx ->
                        ExpenseRowCard(tx, onClick = { onExpenseClick(tx) })
                    }
                }
            }
        }

        item { Spacer(Modifier.height(76.dp)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimelineTab(
    transactions: List<ExpenseRecord>,
    trashedTransactions: List<ExpenseRecord>,
    selectedCategory: String,
    onCategorySelect: (String) -> Unit,
    selectedMethod: String,
    onMethodSelect: (String) -> Unit,
    selectedApp: String,
    onAppSelect: (String) -> Unit,
    showTrash: Boolean,
    onToggleTrash: (Boolean) -> Unit,
    onlyNeedsReview: Boolean,
    onToggleNeedsReview: (Boolean) -> Unit,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onExpenseClick: (ExpenseRecord) -> Unit,
    onRestoreTrash: (String) -> Unit,
    onDeleteForever: (String) -> Unit,
    onEmptyTrash: () -> Unit
) {
    var filtersExpanded by remember { mutableStateOf(true) }

    val availableApps = remember(transactions) {
        listOf("All") + transactions.map { it.appName.ifBlank { it.source } }.distinct().sorted()
    }
    val activeFilterCount = (if (selectedCategory != "All") 1 else 0) +
        (if (selectedMethod != "All") 1 else 0) +
        (if (selectedApp != "All") 1 else 0)
    val reviewCount = remember(transactions) { transactions.count { it.status == "needs_review" } }

    val filtered = remember(transactions, selectedCategory, selectedMethod, selectedApp, onlyNeedsReview, searchQuery) {
        transactions.filter { tx ->
            val catOk = selectedCategory == "All" || tx.category == selectedCategory
            val methodOk = when (selectedMethod) {
                "All" -> true
                "Card" -> tx.paymentMethod.contains("Card", ignoreCase = true)
                else -> tx.paymentMethod.equals(selectedMethod, ignoreCase = true)
            }
            val appNameOrSource = tx.appName.ifBlank { tx.source }
            val appOk = selectedApp == "All" || appNameOrSource.equals(selectedApp, ignoreCase = true)
            val statusOk = !onlyNeedsReview || tx.status == "needs_review"
            val q = searchQuery.trim()
            val queryOk = q.isBlank() ||
                tx.merchant.contains(q, ignoreCase = true) ||
                tx.category.contains(q, ignoreCase = true) ||
                tx.upiId.contains(q, ignoreCase = true) ||
                tx.appName.contains(q, ignoreCase = true) ||
                tx.paymentMethod.contains(q, ignoreCase = true) ||
                tx.note.contains(q, ignoreCase = true)
            catOk && methodOk && appOk && statusOk && queryOk
        }
    }

    val groupedByDay = remember(filtered) {
        val map = linkedMapOf<String, MutableList<ExpenseRecord>>()
        val fmt = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
        for (tx in filtered) {
            val key = fmt.format(Date(tx.occurredAtMs))
            map.getOrPut(key) { mutableListOf() }.add(tx)
        }
        map.values.map { list ->
            DayGroup(
                label = formatDayHeading(list.first().occurredAtMs),
                total = list.sumOf { it.amount },
                items = list
            )
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 88.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    label = { Text("Search shop, card, app, or note...") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = !showTrash && !onlyNeedsReview,
                        onClick = {
                            onToggleTrash(false)
                            onToggleNeedsReview(false)
                        },
                        label = { Text("All (${transactions.size})") }
                    )
                    FilterChip(
                        selected = onlyNeedsReview && !showTrash,
                        onClick = {
                            onToggleTrash(false)
                            onToggleNeedsReview(!onlyNeedsReview)
                        },
                        label = { Text(if (reviewCount > 0) "To Check ($reviewCount)" else "To Check") }
                    )
                    FilterChip(
                        selected = showTrash,
                        onClick = { onToggleTrash(!showTrash) },
                        label = { Text("🗑 Trash (${trashedTransactions.size})") }
                    )
                    if (!showTrash) {
                        AssistChip(
                            onClick = { filtersExpanded = !filtersExpanded },
                            label = {
                                Text(
                                    if (filtersExpanded) "Hide Filters ▲"
                                    else if (activeFilterCount > 0) "Show Filters ($activeFilterCount) ▼"
                                    else "Show Filters ▼",
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        )
                    }
                    if (!showTrash && activeFilterCount > 0) {
                        TextButton(onClick = {
                            onCategorySelect("All")
                            onMethodSelect("All")
                            onAppSelect("All")
                        }) {
                            Text("Reset All", color = CoralExpense, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        if (!showTrash && filtersExpanded) {
            item {
                ElevatedCard(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Paid Using", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf("All", "UPI", "UPI Lite", "Credit Card", "Debit Card", "Cash").forEach { method ->
                                    FilterChip(
                                        selected = selectedMethod == method,
                                        onClick = { onMethodSelect(if (selectedMethod == method && method != "All") "All" else method) },
                                        label = { Text(if (method == "All") "All Methods" else method) }
                                    )
                                }
                            }
                        }

                        if (availableApps.size > 1) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("App or Card", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    availableApps.forEach { app ->
                                        FilterChip(
                                            selected = selectedApp == app,
                                            onClick = { onAppSelect(if (selectedApp == app && app != "All") "All" else app) },
                                            label = { Text(if (app == "All") "All Apps" else app) }
                                        )
                                    }
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Category", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                if (selectedCategory != "All") {
                                    Text(
                                        "$selectedCategory · Clear",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MintPrimary,
                                        modifier = Modifier.clickable { onCategorySelect("All") }
                                    )
                                } else {
                                    Text(
                                        "Tap any category",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                                    )
                                }
                            }
                            CategoryTileGrid(
                                selected = if (selectedCategory == "All") "" else selectedCategory,
                                onSelect = { cat ->
                                    onCategorySelect(if (selectedCategory == cat) "All" else cat)
                                }
                            )
                        }
                    }
                }
            }
        }

        if (showTrash) {
            if (trashedTransactions.isNotEmpty()) {
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Deleted items can be brought back", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                        TextButton(onClick = onEmptyTrash) { Text("Empty Trash", color = CoralExpense) }
                    }
                }
                items(trashedTransactions, key = { it.id }) { tx ->
                    ElevatedCard(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                                    CategoryBadge(tx.category)
                                    Column {
                                        Text(tx.merchant.ifBlank { "Expense" }, fontWeight = FontWeight.Bold)
                                        Text("${tx.category} · ${tx.appName.ifBlank { tx.source }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                                    }
                                }
                                Text("-${formatInr(tx.amount)}", fontWeight = FontWeight.ExtraBold, color = CoralExpense)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = { onDeleteForever(tx.id) }) { Text("Delete Forever", color = CoralExpense) }
                                Button(onClick = { onRestoreTrash(tx.id) }) { Text("Restore") }
                            }
                        }
                    }
                }
            } else {
                item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                        Text("Trash is empty", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                    }
                }
            }
        } else {
            if (groupedByDay.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                        Text("No matching expenses", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                    }
                }
            } else {
                items(groupedByDay, key = { it.label }) { group ->
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                group.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                            )
                            Text(
                                "-${formatInr(group.total)}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        group.items.forEach { tx ->
                            ExpenseRowCard(tx, onClick = { onExpenseClick(tx) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpenseRowCard(tx: ExpenseRecord, onClick: () -> Unit) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CategoryBadge(tx.category)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            tx.merchant.ifBlank { "Expense" },
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (tx.paymentMethod.isNotBlank()) {
                            val pmLower = tx.paymentMethod.lowercase(Locale.ROOT)
                            val pmBg = when {
                                "credit" in pmLower -> Color(0xFFF3E8FF)
                                "debit" in pmLower -> Color(0xFFDBEAFE)
                                pmLower == "upi" -> MintPrimary.copy(alpha = 0.14f)
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            }
                            val pmFg = when {
                                "credit" in pmLower -> Color(0xFF7E22CE)
                                "debit" in pmLower -> Color(0xFF1D4ED8)
                                pmLower == "upi" -> MintDark
                                else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(pmBg)
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(tx.paymentMethod, color = pmFg, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (tx.status == "needs_review") {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color(0xFFFEF3C7))
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text("Check", color = Color(0xFF92400E), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    val metaParts = listOf(
                        tx.category,
                        tx.appName.ifBlank { tx.source },
                        formatTime(tx.occurredAtMs)
                    ).filter { it.isNotBlank() }
                    Text(
                        metaParts.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (tx.upiId.isNotBlank()) {
                        Text(tx.upiId, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f))
                    }
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    "-${formatInr(tx.amount)}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = CoralExpense
                )
                if (!tx.synced) {
                    Text("Local", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f))
                }
            }
        }
    }
}

@Composable
private fun CategoryBadge(category: String) {
    val color = categoryColor(category)
    val glyph = categoryGlyph(category)
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(color.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center
    ) {
        Text(glyph, fontSize = 18.sp)
    }
}

@Composable
private fun StorageTab(
    context: Context,
    db: ExpenseDatabase,
    localStats: LocalStorageStats,
    onOpenTrash: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("expense", Context.MODE_PRIVATE) }
    val userEmail = prefs.getString("user_email", null).orEmpty()
    var localOnlyMode by remember { mutableStateOf(SyncManager.isLocalOnly(context)) }
    val isSignedIn = !localOnlyMode && SyncManager.isConfigured(context) && SyncManager.isSignedIn(context)

    var cloudStats by remember { mutableStateOf<CloudStorageStats?>(null) }
    var loading by remember { mutableStateOf(false) }
    var backupMsg by remember { mutableStateOf("") }
    var showStatementDialog by remember { mutableStateOf(false) }
    var statementText by remember { mutableStateOf("") }

    val statementFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val msg = withContext(Dispatchers.IO) {
                    try {
                        val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText().orEmpty()
                        val res = StatementImporter.importTextOrCsv(context, content)
                        "Imported ${res.added} expense(s) (${res.skippedDuplicates} duplicates skipped)"
                    } catch (e: Exception) {
                        "Import failed: ${e.message}"
                    }
                }
                backupMsg = msg
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            scope.launch {
                val msg = withContext(Dispatchers.IO) {
                    try {
                        val json = db.exportBackupJson()
                        context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
                        "Backup saved (${localStats.transactionsCount} transactions, ${localStats.rulesCount} rules)"
                    } catch (e: Exception) {
                        "Backup failed: ${e.message}"
                    }
                }
                backupMsg = msg
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val msg = withContext(Dispatchers.IO) {
                    try {
                        val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText().orEmpty()
                        val (txCount, ruleCount) = db.importBackupJson(text)
                        "Restored $txCount new transaction(s) and $ruleCount rule(s)"
                    } catch (e: Exception) {
                        "Restore failed: ${e.message}"
                    }
                }
                backupMsg = msg
            }
        }
    }

    fun refreshCloud() {
        if (!isSignedIn) return
        scope.launch {
            loading = true
            cloudStats = withContext(Dispatchers.IO) { SyncManager.fetchCloudStorageStats(context) }
            loading = false
        }
    }

    LaunchedEffect(isSignedIn) {
        if (isSignedIn) refreshCloud()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 88.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            ElevatedCard(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Where Data Is Saved", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Keep Only on Phone (Offline)", fontWeight = FontWeight.Bold)
                            Text(
                                if (localOnlyMode) "Everything stays strictly on your phone" else "Online sync turns on when signed in",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (localOnlyMode) MintDark else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                            )
                        }
                        Switch(
                            checked = localOnlyMode,
                            onCheckedChange = {
                                localOnlyMode = it
                                SyncManager.setLocalOnly(context, it)
                            }
                        )
                    }
                    HorizontalDivider()
                    Text("Save or Restore Backup File", fontWeight = FontWeight.Bold)
                    Text(
                        "Save a copy of your expenses on your phone or Google Drive, or bring them back anytime.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val stamp = SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(Date())
                                exportLauncher.launch("ExpenseTracker_backup_$stamp.json")
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Save Backup") }
                        OutlinedButton(
                            onClick = { importLauncher.launch(arrayOf("application/json", "text/*")) },
                            modifier = Modifier.weight(1f)
                        ) { Text("Load Backup") }
                    }
                    HorizontalDivider()
                    Text("Add Missing Small Payments", fontWeight = FontWeight.Bold)
                    Text(
                        "For UPI payments under ₹500 that have no SMS: paste copied lines or pick a bank file.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { showStatementDialog = true },
                            modifier = Modifier.weight(1f)
                        ) { Text("Paste Lines") }
                        OutlinedButton(
                            onClick = { statementFileLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain")) },
                            modifier = Modifier.weight(1f)
                        ) { Text("Pick File") }
                    }
                    if (backupMsg.isNotBlank()) {
                        Text(backupMsg, style = MaterialTheme.typography.bodySmall, color = MintDark, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        item {
            ElevatedCard(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Trash (${localStats.trashedCount})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                        Text("Recover accidentally deleted transactions", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                    }
                    OutlinedButton(onClick = onOpenTrash) { Text("Open Trash") }
                }
            }
        }

        item {
            ElevatedCard(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Phone Storage", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                    Text(
                        "Saved privately on this phone (works with zero internet)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Space used on phone", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                        Text(formatBytes(localStats.dbBytes), fontWeight = FontWeight.ExtraBold, color = MintPrimary)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Saved expenses", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                        Text("${localStats.transactionsCount}", fontWeight = FontWeight.Bold)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Items in Trash", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                        Text("${localStats.trashedCount}", fontWeight = FontWeight.Bold)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Remembered shops", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                        Text("${localStats.rulesCount}", fontWeight = FontWeight.Bold)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Waiting to sync online", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                        Text("${localStats.pendingSyncCount}", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        item {
            ElevatedCard(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Online Sync Usage", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                        if (isSignedIn) {
                            TextButton(enabled = !loading, onClick = { refreshCloud() }) {
                                Text(if (loading) "Loading..." else "Refresh")
                            }
                        }
                    }
                    if (localOnlyMode) {
                        Text(
                            "Phone-only mode is ON. Turn it off above whenever you want to sync across phone and website.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    } else if (!isSignedIn) {
                        Text(
                            "Sign in from the Setup tab to see your online storage usage.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    } else {
                        val cs = cloudStats
                        if (cs?.error != null) {
                            Text(cs.error, style = MaterialTheme.typography.bodySmall, color = AmberReview)
                        } else if (cs != null) {
                            val pct = if (cs.dbQuotaBytes > 0) (cs.dbTotalBytes.toFloat() / cs.dbQuotaBytes.toFloat()).coerceIn(0.01f, 1f) else 0f
                            Text(
                                "${formatBytes(cs.dbTotalBytes)} used of ${formatBytes(cs.dbQuotaBytes)} (${"%.2f".format(pct * 100)}%)",
                                fontWeight = FontWeight.Bold
                            )
                            LinearProgressIndicator(
                                progress = { pct },
                                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(999.dp)),
                                color = MintPrimary,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Your synced expenses", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                                Text("${cs.myTransactionsCount}", fontWeight = FontWeight.Bold)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Your online space", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                                Text(formatBytes(cs.myEstimatedBytes), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        item {
            ElevatedCard(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Is My Data Private?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                    Text(
                        if (userEmail.isNotBlank())
                            "Yes — signed in as $userEmail. If you share this app with a friend, they create their own login and only see their own spending, never yours."
                        else
                            "Yes — each person creates their own account and only sees their own expenses. Nobody else can view your spending.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                    )
                }
            }
        }
    }

    if (showStatementDialog) {
        AlertDialog(
            onDismissRequest = { showStatementDialog = false },
            title = { Text("Paste Statement / UPI Lines", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Paste lines copied from GPay, Amazon Pay, Paytm, PhonePe, or bank statements:",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = statementText,
                        onValueChange = { statementText = it },
                        minLines = 4,
                        maxLines = 8,
                        placeholder = { Text("Paid ₹40 to Chai Point via Amazon Pay\nPaid ₹85 to Metro via UPI Lite") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        val res = withContext(Dispatchers.IO) { StatementImporter.importTextOrCsv(context, statementText) }
                        backupMsg = "Imported ${res.added} expense(s) (${res.skippedDuplicates} duplicates skipped)"
                        statementText = ""
                        showStatementDialog = false
                    }
                }) { Text("Import") }
            },
            dismissButton = {
                TextButton(onClick = { showStatementDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SetupTab(
    context: Context,
    notifEnabled: Boolean,
    smsGranted: Boolean,
    batteryUnrestricted: Boolean,
    pendingSyncCount: Int,
    learnedRules: List<MerchantRule>,
    captureLogs: List<CaptureLogEntry>,
    onRequestSms: () -> Unit,
    onDeleteRule: (String) -> Unit,
    onClearLogs: () -> Unit,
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
    var showDiagnostics by remember { mutableStateOf(false) }

    var supabaseConfigured by remember { mutableStateOf(SyncManager.isConfigured(context)) }
    var editingConfig by remember { mutableStateOf(!supabaseConfigured) }
    var configUrl by remember { mutableStateOf(if (supabaseConfigured) SyncManager.getUrl(context) else "") }
    var configKey by remember { mutableStateOf(if (supabaseConfigured) SyncManager.getAnonKey(context) else "") }

    suspend fun requestAuth(signUp: Boolean): Pair<String?, String> = withContext(Dispatchers.IO) {
        try {
            val url = SyncManager.getUrl(context)
            val key = SyncManager.getAnonKey(context)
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
            ElevatedCard(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Step 1: Turn On Auto-Tracking", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                    Text(
                        "Reads payment alerts on your phone from GPay, PhonePe, Paytm, Amazon Pay, CRED & banks — nothing leaves your phone unless you sign in.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Read Payment Alerts", fontWeight = FontWeight.Bold)
                            Text(if (notifEnabled) "On (working)" else "Turn on for GPay, PhonePe & Paytm", style = MaterialTheme.typography.bodySmall, color = if (notifEnabled) MintDark else AmberReview)
                        }
                        Button(onClick = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) {
                            Text(if (notifEnabled) "Change" else "Turn On")
                        }
                    }
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Read Bank SMS Texts", fontWeight = FontWeight.Bold)
                            Text(if (smsGranted) "On (for Credit & Debit cards)" else "Recommended for card alerts", style = MaterialTheme.typography.bodySmall, color = if (smsGranted) MintDark else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                        }
                        OutlinedButton(onClick = onRequestSms) {
                            Text(if (smsGranted) "On" else "Allow")
                        }
                    }
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Keep Running in Background", fontWeight = FontWeight.Bold)
                            Text(
                                if (batteryUnrestricted) "Ready (won't be paused)" else "Stops phone battery saver from pausing tracking",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (batteryUnrestricted) MintDark else AmberReview
                            )
                        }
                        OutlinedButton(onClick = {
                            try {
                                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                            } catch (_: Exception) {
                                openAppInfo(context)
                            }
                        }) {
                            Text(if (batteryUnrestricted) "Change" else "Fix")
                        }
                    }
                    if (!notifEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        Surface(
                            color = Color(0xFFFEF3C7),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("If Android Blocks This Switch", fontWeight = FontWeight.Bold, color = Color(0xFF92400E), style = MaterialTheme.typography.labelLarge)
                                Text(
                                    "Tap Open App Info below → tap the 3-dot menu (top right) → tap Allow restricted settings → come back and turn on Read Payment Alerts.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF78350F)
                                )
                                OutlinedButton(onClick = { openAppInfo(context) }) {
                                    Text("Open App Info")
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            ElevatedCard(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        Modifier.fillMaxWidth().clickable { showDiagnostics = !showDiagnostics },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Advanced Tools & Logs (${captureLogs.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                            Text("Test sample SMS text or inspect recent alerts", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                        }
                        Text(if (showDiagnostics) "Hide" else "Show", color = MintPrimary, fontWeight = FontWeight.Bold)
                    }
                    if (showDiagnostics) {
                        HorizontalDivider()
                        Text("Simulate Payment Notification / SMS", fontWeight = FontWeight.Bold)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                "Axis ₹11k" to "INR 11000.00 debited A/c no. XX3997 12-12-26 UPI/P2A/765150003466/MOHAMMED SHAMSHUDDI Not you? SMS BLOCKUPI Cust ID to 919951860002 Axis Bank",
                                "CRED Due" to "mobile postpaid bill generated tap to pay ₹824.82 towards Airtel Postpaid. ignore if you've already paid.",
                                "Jupiter" to "You spent ₹250 at Blinkit via Jupiter · Earned 5 Jewels",
                                "Kiwi" to "Paid ₹650 to Zomato via Kiwi · Earned 20 KCoins",
                                "Navi" to "₹95 paid to Tea Stall via Navi UPI · Earn Navi Coins",
                                "PhonePe" to "Payment of ₹420 to Metro Card via PhonePe successful",
                                "Yes Bank CC" to "INR 386.40 spent on YES BANK Credit Card ending 4521 at Zomato"
                            ).forEach { (label, sample) ->
                                AssistChip(onClick = { testText = sample }, label = { Text(label) })
                            }
                        }
                        OutlinedTextField(
                            value = testText,
                            onValueChange = { testText = it },
                            label = { Text("Sample notification or SMS text") },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                val outcome = Capture.captureAndStore(
                                    context = context,
                                    text = testText,
                                    source = "notification",
                                    packageName = ""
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
                            Text(testResult, style = MaterialTheme.typography.bodySmall, color = MintDark, fontWeight = FontWeight.SemiBold)
                        }
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Recent Raw Alerts (${captureLogs.size})", fontWeight = FontWeight.Bold)
                            if (captureLogs.isNotEmpty()) {
                                TextButton(onClick = onClearLogs) { Text("Clear") }
                            }
                        }
                        if (captureLogs.isEmpty()) {
                            Text(
                                "No alerts logged yet.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                            )
                        } else {
                            captureLogs.forEach { log ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("${log.origin} (${log.source})", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                                        Text(formatTime(log.createdAtMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f))
                                    }
                                    Text(
                                        log.outcome,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (log.outcome.startsWith("Saved")) MintDark else AmberReview
                                    )
                                    Text(
                                        log.preview,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            ElevatedCard(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Remembered Shops (${learnedRules.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                    if (learnedRules.isEmpty()) {
                        Text(
                            "No saved shops yet. Tap any expense to pick a category and we'll remember it automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    } else {
                        learnedRules.forEach { rule ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(rule.pattern, fontWeight = FontWeight.Bold)
                                    Text("→ ${rule.category}", style = MaterialTheme.typography.bodySmall, color = categoryColor(rule.category))
                                }
                                TextButton(onClick = { onDeleteRule(rule.pattern) }) {
                                    Text("Remove", color = CoralExpense)
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            ElevatedCard(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Step 2: Online Sync & Website", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                        if (supabaseConfigured && !editingConfig) {
                            TextButton(onClick = { editingConfig = true }) { Text("Server Key") }
                        }
                    }
                    if (!supabaseConfigured || editingConfig) {
                        Text(
                            "Advanced: paste your cloud project address and key if you want to connect your own server.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                        )
                        OutlinedTextField(
                            value = configUrl,
                            onValueChange = { configUrl = it },
                            label = { Text("Supabase URL (https://xxx.supabase.co)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = configKey,
                            onValueChange = { configKey = it },
                            label = { Text("Supabase Anon Key") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                SyncManager.saveConfig(context, configUrl, configKey)
                                supabaseConfigured = SyncManager.isConfigured(context)
                                if (supabaseConfigured) {
                                    editingConfig = false
                                    syncStatus = "Cloud config saved. Sign in below to sync."
                                } else {
                                    syncStatus = "Enter a valid https:// Supabase URL and Anon Key."
                                }
                            }) { Text("Save Cloud Config") }
                            if (supabaseConfigured) {
                                OutlinedButton(onClick = { editingConfig = false }) { Text("Cancel") }
                            }
                        }
                    }
                    if (supabaseConfigured && !editingConfig) {
                        if (token == null) {
                            Text("Sign in with the same email/password used on Vercel ($pendingSyncCount pending).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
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
                                                prefs.edit()
                                                    .putString("access_token", t)
                                                    .putString("user_email", email.trim())
                                                    .apply()
                                                token = t
                                                val res = withContext(Dispatchers.IO) { SyncManager.syncBlocking(context, pullRemote = true) }
                                                syncStatus = res.error ?: "$msg · Synced (${res.pushed} pushed, ${res.pulled} fetched)"
                                                onRefreshStatus()
                                            } else {
                                                syncStatus = msg
                                            }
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
                                                prefs.edit()
                                                    .putString("access_token", t)
                                                    .putString("user_email", email.trim())
                                                    .apply()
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
                            Text("Signed in · $pendingSyncCount pending upload", style = MaterialTheme.typography.bodySmall, color = MintDark, fontWeight = FontWeight.SemiBold)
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
                                    prefs.edit().remove("access_token").remove("refresh_token").remove("user_email").apply()
                                    token = null
                                    syncStatus = "Signed out"
                                }) { Text("Sign out") }
                            }
                        }
                    }
                    if (syncStatus.isNotBlank()) {
                        Text(syncStatus, style = MaterialTheme.typography.bodySmall, color = MintPrimary)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditExpenseDialog(
    expense: ExpenseRecord,
    onDismiss: () -> Unit,
    onSave: (amount: Double, merchant: String, category: String, note: String, occurredAtMs: Long, saveRule: Boolean) -> Unit,
    onDelete: () -> Unit
) {
    val initialAmount = remember(expense.id, expense.amount) {
        if (expense.amount % 1.0 == 0.0) expense.amount.toLong().toString()
        else "%.2f".format(Locale.US, expense.amount).trimEnd('0').trimEnd('.')
    }
    var amountText by remember(expense.id) { mutableStateOf(initialAmount) }
    var merchant by remember(expense.id) { mutableStateOf(expense.merchant) }
    var category by remember(expense.id) { mutableStateOf(expense.category) }
    var note by remember(expense.id) { mutableStateOf(expense.note) }
    var occurredAtMs by remember(expense.id) { mutableStateOf(expense.occurredAtMs) }
    var showDatePicker by remember { mutableStateOf(false) }
    var saveRule by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf("") }

    if (showDatePicker) {
        ExpenseDatePickerDialog(
            initialMs = occurredAtMs,
            onDismiss = { showDatePicker = false },
            onDateSelected = { selectedUtcMs ->
                occurredAtMs = combineDateWithReferenceTime(selectedUtcMs, occurredAtMs)
                showDatePicker = false
            }
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 20.dp)
                .heightIn(max = 760.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Edit Expense", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                        Text(
                            "${expense.paymentMethod.ifBlank { "Payment" }} · ${expense.appName.ifBlank { expense.source }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Text("✕", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AssistChip(
                        onClick = { showDatePicker = true },
                        label = {
                            Text(
                                "📅 ${formatDateChipLabel(occurredAtMs)} ▾",
                                fontWeight = FontWeight.SemiBold,
                                color = MintDark
                            )
                        }
                    )
                }

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f), RoundedCornerShape(18.dp))
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "AMOUNT SPENT (TAP TO EDIT)",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                "- ₹ ",
                                fontSize = 30.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = CoralExpense
                            )
                            Box(contentAlignment = Alignment.Center) {
                                if (amountText.isEmpty()) {
                                    Text(
                                        "0",
                                        fontSize = 32.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f)
                                    )
                                }
                                BasicTextField(
                                    value = amountText,
                                    onValueChange = { input ->
                                        val clean = input.filter { it.isDigit() || it == '.' }
                                        if (clean.count { it == '.' } <= 1) amountText = clean
                                    },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    singleLine = true,
                                    cursorBrush = SolidColor(MintPrimary),
                                    textStyle = TextStyle(
                                        fontSize = 32.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = CoralExpense,
                                        textAlign = TextAlign.Center
                                    ),
                                    modifier = Modifier.width(IntrinsicSize.Min).defaultMinSize(minWidth = 28.dp)
                                )
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Category *", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        Text(category, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MintPrimary)
                    }
                    CategoryTileGrid(selected = category, onSelect = { category = it })
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Paid to *", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = merchant,
                        onValueChange = { merchant = it },
                        placeholder = { Text("Shop or person") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Note (optional)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        placeholder = { Text("Add any short note") },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                val ruleLabel = expense.upiId.ifBlank { merchant.trim() }
                if (ruleLabel.isNotBlank() && category != "Other") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { saveRule = !saveRule }
                    ) {
                        Checkbox(checked = saveRule, onCheckedChange = { saveRule = it })
                        Text(
                            "Remember \"$ruleLabel\" as $category next time",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                if (expense.rawText.isNotBlank()) {
                    Text(
                        "Alert message: ${expense.rawText}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                    )
                }

                if (errorMsg.isNotBlank()) {
                    Text(errorMsg, color = CoralExpense, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDelete,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.height(50.dp)
                    ) {
                        Text("Trash", color = CoralExpense, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = {
                            val parsedAmt = amountText.toDoubleOrNull()
                            if (parsedAmt == null || parsedAmt <= 0.0) {
                                errorMsg = "Please enter an amount greater than 0"
                            } else {
                                onSave(parsedAmt, merchant, category, note, occurredAtMs, saveRule)
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MintPrimary, contentColor = Color.White),
                        modifier = Modifier.weight(1f).height(50.dp)
                    ) {
                        Text("Save Changes", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddExpenseDialog(
    recentMerchants: List<String>,
    onDismiss: () -> Unit,
    onSave: (amount: Double, merchant: String, category: String, note: String, method: String, occurredAtMs: Long) -> Unit
) {
    var amount by remember { mutableStateOf("") }
    var merchant by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Food & Groceries") }
    var note by remember { mutableStateOf("") }
    var method by remember { mutableStateOf("Cash") }
    var occurredAtMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var showDatePicker by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf("") }

    if (showDatePicker) {
        ExpenseDatePickerDialog(
            initialMs = occurredAtMs,
            onDismiss = { showDatePicker = false },
            onDateSelected = { selectedUtcMs ->
                occurredAtMs = combineDateWithReferenceTime(selectedUtcMs, System.currentTimeMillis())
                showDatePicker = false
            }
        )
    }

    val quickShops = remember(recentMerchants) {
        if (recentMerchants.isNotEmpty()) recentMerchants
        else listOf("Tea / Snacks", "Groceries", "Auto / Cab", "Lunch", "Medical Store")
    }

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

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 18.dp)
                .heightIn(max = 780.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("New Expense", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                        Text(
                            "Just 4 steps: Amount, Category, Paid to, and Note.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Text("✕", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // Context pills matching reference screenshot
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("Cash" to "💵 Cash", "UPI" to "📲 UPI", "Credit Card" to "💳 Card").forEach { (value, label) ->
                        FilterChip(
                            selected = method == value,
                            onClick = { method = value },
                            label = { Text(label, fontWeight = FontWeight.SemiBold) }
                        )
                    }
                    AssistChip(
                        onClick = { showDatePicker = true },
                        label = {
                            Text(
                                "📅 ${formatDateChipLabel(occurredAtMs)} ▾",
                                fontWeight = FontWeight.SemiBold,
                                color = MintDark
                            )
                        }
                    )
                    AssistChip(
                        onClick = {
                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                                putExtra(RecognizerIntent.EXTRA_PROMPT, "Say: spent 250 on lunch")
                            }
                            try {
                                voiceLauncher.launch(intent)
                            } catch (_: Exception) {
                                errorMsg = "Voice input isn't available on this phone"
                            }
                        },
                        label = { Text("🎤 Speak", fontWeight = FontWeight.SemiBold, color = MintDark) }
                    )
                }

                // Step 1: Big Hero Amount Card
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f), RoundedCornerShape(18.dp))
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp, horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "1. AMOUNT SPENT (INR)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                "- ₹ ",
                                fontSize = 30.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = CoralExpense
                            )
                            Box(contentAlignment = Alignment.Center) {
                                if (amount.isEmpty()) {
                                    Text(
                                        "0",
                                        fontSize = 34.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f)
                                    )
                                }
                                BasicTextField(
                                    value = amount,
                                    onValueChange = { input ->
                                        val clean = input.filter { it.isDigit() || it == '.' }
                                        if (clean.count { it == '.' } <= 1) amount = clean
                                    },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    singleLine = true,
                                    cursorBrush = SolidColor(MintPrimary),
                                    textStyle = TextStyle(
                                        fontSize = 34.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        textAlign = TextAlign.Center
                                    ),
                                    modifier = Modifier.width(IntrinsicSize.Min).defaultMinSize(minWidth = 28.dp)
                                )
                            }
                        }
                    }
                }

                // Step 2: 4-Column Category Tile Grid
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("2. Category *", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        Text(
                            category,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MintPrimary
                        )
                    }
                    CategoryTileGrid(selected = category, onSelect = { category = it })
                }

                // Step 3: Paid to + Quick Pick Pills
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("3. Paid to *", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = merchant,
                        onValueChange = {
                            merchant = it
                            val suggested = CategoryClassifier.suggestForManualInput(it)
                            if (suggested != "Other") category = suggested
                        },
                        placeholder = { Text("Shop or person (e.g. Swiggy, Tea stall)") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        quickShops.forEach { shop ->
                            AssistChip(
                                onClick = {
                                    merchant = shop
                                    val suggested = CategoryClassifier.suggestForManualInput(shop)
                                    if (suggested != "Other") category = suggested
                                },
                                label = { Text(shop, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                }

                // Step 4: Note
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("4. Note (optional)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        placeholder = { Text("e.g. Lunch with friends, milk 2L") },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (errorMsg.isNotBlank()) {
                    Text(errorMsg, color = CoralExpense, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                }

                Button(
                    onClick = {
                        val amt = amount.toDoubleOrNull()
                        if (amt == null || amt <= 0.0) {
                            errorMsg = "Please enter an amount greater than 0"
                        } else {
                            onSave(amt, merchant.trim().ifBlank { "$method expense" }, category, note.trim(), method, occurredAtMs)
                        }
                    },
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MintPrimary, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                ) {
                    Text("Save Expense", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                }
            }
        }
    }
}

@Composable
private fun CategoryTileGrid(selected: String, onSelect: (String) -> Unit) {
    val rows = remember { CategoryClassifier.CATEGORIES.chunked(4) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { rowCats ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowCats.forEach { cat ->
                    val color = categoryColor(cat)
                    val isSelected = selected == cat
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isSelected) MintPrimary.copy(alpha = 0.09f) else MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .weight(1f)
                            .height(86.dp)
                            .border(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) MintPrimary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f),
                                shape = RoundedCornerShape(16.dp)
                            )
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onSelect(cat) }
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(color.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(categoryGlyph(cat), fontSize = 17.sp)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                categoryTileLabel(cat),
                                fontSize = 11.sp,
                                lineHeight = 13.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) MintDark else MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                repeat(4 - rowCats.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

private fun categoryTileLabel(category: String): String = when (category) {
    "Food & Groceries" -> "Food &\nGroceries"
    else -> category
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpenseDatePickerDialog(
    initialMs: Long,
    onDismiss: () -> Unit,
    onDateSelected: (Long) -> Unit
) {
    val initialUtcMs = remember(initialMs) {
        val localCal = Calendar.getInstance().apply { timeInMillis = initialMs }
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(localCal.get(Calendar.YEAR), localCal.get(Calendar.MONTH), localCal.get(Calendar.DAY_OF_MONTH))
        }.timeInMillis
    }
    val state = rememberDatePickerState(initialSelectedDateMillis = initialUtcMs)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(
                onClick = {
                    val chosen = state.selectedDateMillis ?: initialUtcMs
                    onDateSelected(chosen)
                }
            ) { Text("Done") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    ) {
        DatePicker(state = state)
    }
}

private fun combineDateWithReferenceTime(selectedUtcMs: Long, referenceLocalMs: Long): Long {
    val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = selectedUtcMs }
    val refCal = Calendar.getInstance().apply { timeInMillis = referenceLocalMs }
    refCal.set(Calendar.YEAR, utcCal.get(Calendar.YEAR))
    refCal.set(Calendar.MONTH, utcCal.get(Calendar.MONTH))
    refCal.set(Calendar.DAY_OF_MONTH, utcCal.get(Calendar.DAY_OF_MONTH))
    return refCal.timeInMillis
}

private fun formatDateChipLabel(ms: Long): String {
    val keyFmt = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
    val now = Calendar.getInstance()
    val todayKey = keyFmt.format(now.time)
    now.add(Calendar.DAY_OF_YEAR, -1)
    val yestKey = keyFmt.format(now.time)
    val target = keyFmt.format(Date(ms))
    return when (target) {
        todayKey -> "Today"
        yestKey -> "Yesterday"
        else -> SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(ms))
    }
}

private data class CategorySummary(val category: String, val total: Double, val count: Int)
private data class AppSummary(val appName: String, val total: Double, val count: Int, val paymentMethod: String)
private data class MerchantSummary(val merchant: String, val total: Double, val count: Int, val category: String)
private data class DayBar(val dayKey: String, val label: String, val dateLabel: String, val total: Double)
private data class DayGroup(val label: String, val total: Double, val items: List<ExpenseRecord>)

private fun bucketFor(tx: ExpenseRecord): WalletBucket {
    val method = tx.paymentMethod.lowercase(Locale.ROOT)
    val src = tx.source.lowercase(Locale.ROOT)
    return when {
        src == "cash" || src == "manual" || method == "cash" -> WalletBucket.CASH
        "card" in method || method == "net banking" || method == "bank" || src in setOf("card_alert", "net_banking") -> WalletBucket.BANK
        "upi" in method || method == "wallet" || src == "notification" -> WalletBucket.UPI
        else -> WalletBucket.BANK
    }
}

private fun buildLast7Days(transactions: List<ExpenseRecord>): List<DayBar> {
    val cal = Calendar.getInstance()
    val keyFmt = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
    val lblFmt = SimpleDateFormat("EEE", Locale.getDefault())
    val fullFmt = SimpleDateFormat("EEEE, dd MMM", Locale.getDefault())
    val totalsByDay = linkedMapOf<String, Triple<String, String, Double>>()

    cal.add(Calendar.DAY_OF_YEAR, -6)
    repeat(7) {
        val d = cal.time
        totalsByDay[keyFmt.format(d)] = Triple(lblFmt.format(d), fullFmt.format(d), 0.0)
        cal.add(Calendar.DAY_OF_YEAR, 1)
    }

    for (tx in transactions) {
        val key = keyFmt.format(Date(tx.occurredAtMs))
        val cur = totalsByDay[key] ?: continue
        totalsByDay[key] = Triple(cur.first, cur.second, cur.third + tx.amount)
    }
    return totalsByDay.entries.map { (k, v) -> DayBar(k, v.first, v.second, v.third) }
}

private fun categoryColor(category: String): Color = when (category) {
    "Food & Groceries" -> MintPrimary
    "Dining" -> Color(0xFFFF7A45)
    "Transport" -> Color(0xFF3B82F6)
    "Fuel" -> Color(0xFFEF4444)
    "Shopping" -> Color(0xFFA855F7)
    "Bills" -> Color(0xFF06B6D4)
    "Medical" -> Color(0xFFEC4899)
    "Entertainment" -> Color(0xFFF59E0B)
    "Transfers" -> Color(0xFF6366F1)
    else -> Color(0xFF64748B)
}

private fun categoryGlyph(category: String): String = when (category) {
    "Food & Groceries" -> "🛒"
    "Dining" -> "🍽"
    "Transport" -> "🚗"
    "Fuel" -> "⛽"
    "Shopping" -> "🛍"
    "Bills" -> "⚡"
    "Medical" -> "💊"
    "Entertainment" -> "🎬"
    "Transfers" -> "🔁"
    else -> "🏷"
}

private fun formatInr(amount: Double): String {
    val fmt = NumberFormat.getCurrencyInstance(Locale("en", "IN"))
    fmt.maximumFractionDigits = if (amount % 1.0 == 0.0) 0 else 2
    return fmt.format(amount)
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 KB"
    if (bytes < 1024L) return "$bytes B"
    if (bytes < 1024L * 1024L) return "${"%.1f".format(bytes / 1024.0)} KB"
    return "${"%.2f".format(bytes / (1024.0 * 1024.0))} MB"
}

private fun compactInr(amount: Double): String {
    return if (amount >= 1000) "₹${(amount / 1000.0).let { "%.1fk".format(it) }}"
    else "₹${amount.toInt()}"
}

private fun formatTime(ms: Long): String {
    return SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(ms))
}

private fun formatDayHeading(ms: Long): String {
    val d = Date(ms)
    val keyFmt = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
    val dayName = SimpleDateFormat("EEEE", Locale.getDefault()).format(d)
    val now = Calendar.getInstance()
    val todayKey = keyFmt.format(now.time)
    now.add(Calendar.DAY_OF_YEAR, -1)
    val yestKey = keyFmt.format(now.time)
    val targetKey = keyFmt.format(d)
    return when (targetKey) {
        todayKey -> "Today · $dayName"
        yestKey -> "Yesterday · $dayName"
        else -> SimpleDateFormat("EEE, dd MMM yyyy", Locale.getDefault()).format(d)
    }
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

private fun isBatteryUnrestricted(context: Context): Boolean {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
    return pm.isIgnoringBatteryOptimizations(context.packageName)
}

private fun openAppInfo(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
    }
    context.startActivity(intent)
}
