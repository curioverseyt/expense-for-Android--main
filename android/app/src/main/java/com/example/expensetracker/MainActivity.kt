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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    onToggleTheme: () -> Unit
) {
    val context = LocalContext.current
    val db = remember { ExpenseDatabase.get(context) }

    var currentTab by remember { mutableStateOf(AppTab.OVERVIEW) }
    var period by remember { mutableStateOf(TimePeriod.MONTH) }
    var wallet by remember { mutableStateOf(WalletBucket.ALL) }
    var selectedCategory by remember { mutableStateOf("All") }
    var selectedMethod by remember { mutableStateOf("All") }
    var onlyNeedsReview by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    var allTransactions by remember { mutableStateOf(emptyList<ExpenseRecord>()) }
    var learnedRules by remember { mutableStateOf(emptyList<MerchantRule>()) }
    var captureLogs by remember { mutableStateOf(emptyList<CaptureLogEntry>()) }
    var localStats by remember { mutableStateOf(LocalStorageStats(0L, 0, 0, 0, 0)) }
    var pendingSyncCount by remember { mutableIntStateOf(0) }
    var notifEnabled by remember { mutableStateOf(isNotificationServiceEnabled(context)) }
    var smsGranted by remember { mutableStateOf(isSmsGranted(context)) }
    var batteryUnrestricted by remember { mutableStateOf(isBatteryUnrestricted(context)) }

    var editingExpense by remember { mutableStateOf<ExpenseRecord?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }

    fun reloadAll() {
        allTransactions = db.getTransactions(limit = 1000)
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
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(MintPrimary),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("₹", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                        }
                        Column {
                            Text("SpendFlow", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                            Text(
                                if (notifEnabled) "Auto-capture active" else "Tap Setup to enable UPI capture",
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
                                "$needsReviewCount review",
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
                        currentTab = AppTab.TIMELINE
                    },
                    onExpenseClick = { editingExpense = it }
                )

                AppTab.TIMELINE -> TimelineTab(
                    transactions = walletTransactions,
                    selectedCategory = selectedCategory,
                    onCategorySelect = { selectedCategory = it },
                    selectedMethod = selectedMethod,
                    onMethodSelect = { selectedMethod = it },
                    onlyNeedsReview = onlyNeedsReview,
                    onToggleNeedsReview = { onlyNeedsReview = it },
                    searchQuery = searchQuery,
                    onSearchChange = { searchQuery = it },
                    onExpenseClick = { editingExpense = it }
                )

                AppTab.STORAGE -> StorageTab(
                    context = context,
                    localStats = localStats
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
    val topMerchants = remember(walletTransactions) {
        walletTransactions.groupBy { it.merchant.ifBlank { "Expense" } }
            .map { (merchant, list) ->
                MerchantSummary(merchant, list.sumOf { it.amount }, list.size, list.first().category)
            }
            .sortedByDescending { it.total }
            .take(5)
    }
    val dailyBars = remember(walletTransactions) { buildLast7Days(walletTransactions) }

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
                            Text("Enable automatic UPI capture", fontWeight = FontWeight.Bold, color = Color(0xFF9A3412))
                            Text(
                                "Turn on Notification Access so GPay, PhonePe & Paytm payments log automatically.",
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
                            Text("$needsReviewCount expenses need category review", fontWeight = FontWeight.Bold, color = Color(0xFF92400E))
                            Text(
                                "Categorize once to auto-classify future payments to that UPI ID or merchant.",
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

        // Last 7 Days Rhythm Card
        item {
            ElevatedCard(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("Last 7 Days", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                    val maxBar = dailyBars.maxOfOrNull { it.total }?.coerceAtLeast(1.0) ?: 1.0
                    Row(
                        modifier = Modifier.fillMaxWidth().height(124.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        dailyBars.forEach { bar ->
                            val frac = (bar.total / maxBar).toFloat().coerceIn(0.06f, 1f)
                            Column(
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Bottom
                            ) {
                                if (bar.total > 0) {
                                    Text(
                                        compactInr(bar.total),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 9.sp,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                                        maxLines = 1
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Box(
                                    modifier = Modifier
                                        .width(20.dp)
                                        .fillMaxHeight(frac * 0.68f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (bar.total > 0) MintPrimary else MaterialTheme.colorScheme.surfaceVariant)
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(bar.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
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

        if (walletTransactions.isNotEmpty()) {
            item {
                Text("Recent Activity", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
            }
            items(walletTransactions.take(5), key = { it.id }) { tx ->
                ExpenseRowCard(tx, onClick = { onExpenseClick(tx) })
            }
        }

        item { Spacer(Modifier.height(76.dp)) }
    }
}

@Composable
private fun TimelineTab(
    transactions: List<ExpenseRecord>,
    selectedCategory: String,
    onCategorySelect: (String) -> Unit,
    selectedMethod: String,
    onMethodSelect: (String) -> Unit,
    onlyNeedsReview: Boolean,
    onToggleNeedsReview: (Boolean) -> Unit,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onExpenseClick: (ExpenseRecord) -> Unit
) {
    val filtered = remember(transactions, selectedCategory, selectedMethod, onlyNeedsReview, searchQuery) {
        transactions.filter { tx ->
            val catOk = selectedCategory == "All" || tx.category == selectedCategory
            val methodOk = when (selectedMethod) {
                "All" -> true
                "Card" -> tx.paymentMethod.contains("Card", ignoreCase = true)
                else -> tx.paymentMethod.equals(selectedMethod, ignoreCase = true)
            }
            val statusOk = !onlyNeedsReview || tx.status == "needs_review"
            val q = searchQuery.trim()
            val queryOk = q.isBlank() ||
                tx.merchant.contains(q, ignoreCase = true) ||
                tx.category.contains(q, ignoreCase = true) ||
                tx.upiId.contains(q, ignoreCase = true) ||
                tx.appName.contains(q, ignoreCase = true) ||
                tx.paymentMethod.contains(q, ignoreCase = true) ||
                tx.note.contains(q, ignoreCase = true)
            catOk && methodOk && statusOk && queryOk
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

    Column(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                label = { Text("Search merchant, card, bank, UPI ID...") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf("All", "UPI", "Credit Card", "Debit Card", "Cash")) { method ->
                    FilterChip(
                        selected = selectedMethod == method,
                        onClick = { onMethodSelect(method) },
                        label = { Text(if (method == "All") "All Methods" else method) }
                    )
                }
            }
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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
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
                                Text("Review", color = Color(0xFF92400E), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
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
    localStats: LocalStorageStats
) {
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("expense", Context.MODE_PRIVATE) }
    val userEmail = prefs.getString("user_email", null).orEmpty()
    val isSignedIn = SyncManager.isConfigured(context) && SyncManager.isSignedIn(context)

    var cloudStats by remember { mutableStateOf<CloudStorageStats?>(null) }
    var loading by remember { mutableStateOf(false) }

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
                    Text("On-Device SQLite Storage", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                    Text(
                        "Stored privately on your phone in expenses.db",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Database file size", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                        Text(formatBytes(localStats.dbBytes), fontWeight = FontWeight.ExtraBold, color = MintPrimary)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Stored transactions", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                        Text("${localStats.transactionsCount}", fontWeight = FontWeight.Bold)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Merchant rules", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                        Text("${localStats.rulesCount}", fontWeight = FontWeight.Bold)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Pending cloud upload", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                        Text("${localStats.pendingSyncCount}", fontWeight = FontWeight.Bold)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Debug raw alerts", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                        Text("${localStats.logsCount} / 25", fontWeight = FontWeight.Bold)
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
                        Text("Cloud Database (Supabase)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                        if (isSignedIn) {
                            TextButton(enabled = !loading, onClick = { refreshCloud() }) {
                                Text(if (loading) "Loading..." else "Refresh")
                            }
                        }
                    }
                    if (!isSignedIn) {
                        Text(
                            "Sign in from the Setup tab to view cloud database storage usage.",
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
                                Text("Your cloud transactions", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                                Text("${cs.myTransactionsCount}", fontWeight = FontWeight.Bold)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Your cloud data footprint", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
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
                    Text("Account Privacy & Sharing", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                    Text(
                        if (userEmail.isNotBlank())
                            "Signed in as $userEmail. Supabase Row Level Security (RLS) isolates your data — anyone else who installs this app and signs up with their own email cannot see your expenses."
                        else
                            "Supabase Row Level Security (RLS) isolates each user's transactions by account. Users who sign up with their own email cannot see your data.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                    )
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
                    Text("Automatic Capture Permissions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                    Text(
                        "Captures GPay, PhonePe, Paytm, BHIM, Amazon Pay, CRED, WhatsApp Pay, Jupiter, Fi, Slice, Navi & Bank SMS alerts automatically on-device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Notification Access", fontWeight = FontWeight.Bold)
                            Text(if (notifEnabled) "Enabled" else "Required for UPI apps", style = MaterialTheme.typography.bodySmall, color = if (notifEnabled) MintDark else AmberReview)
                        }
                        Button(onClick = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) {
                            Text(if (notifEnabled) "Manage" else "Enable")
                        }
                    }
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Bank SMS Capture", fontWeight = FontWeight.Bold)
                            Text(if (smsGranted) "Enabled (auto-deduplicated)" else "Recommended fallback", style = MaterialTheme.typography.bodySmall, color = if (smsGranted) MintDark else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                        }
                        OutlinedButton(onClick = onRequestSms) {
                            Text(if (smsGranted) "Granted" else "Grant")
                        }
                    }
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Background Battery", fontWeight = FontWeight.Bold)
                            Text(
                                if (batteryUnrestricted) "Unrestricted (recommended)" else "May sleep on Xiaomi/Samsung/OnePlus",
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
                            Text(if (batteryUnrestricted) "Manage" else "Fix")
                        }
                    }
                    if (!notifEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        Surface(
                            color = Color(0xFFFEF3C7),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Android 13+ Sideloaded APK Tip", fontWeight = FontWeight.Bold, color = Color(0xFF92400E), style = MaterialTheme.typography.labelLarge)
                                Text(
                                    "If Notification Access says \"Restricted setting\", tap Open App Info below -> tap the 3-dot menu (top right) -> Allow restricted settings -> then enable Notification Access.",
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
                    Text("Test Payment Parser & Classifier", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "GPay ₹250" to "Paid ₹250 to Swiggy via Google Pay",
                            "Yes Bank CC" to "INR 386.40 spent on YES BANK Credit Card ending 4521 at Zomato",
                            "ICICI DC" to "Rs 500.00 debited from ICICI Debit Card XX8899 at Shell",
                            "Unknown UPI" to "Paid ₹320 to ramesh@okaxis via Paytm"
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
                        Text(testResult, style = MaterialTheme.typography.bodySmall, color = MintDark, fontWeight = FontWeight.SemiBold)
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
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Recent Raw Alerts (${captureLogs.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                        if (captureLogs.isNotEmpty()) {
                            TextButton(onClick = onClearLogs) { Text("Clear") }
                        }
                    }
                    if (captureLogs.isEmpty()) {
                        Text(
                            "No payment notifications or SMS alerts seen yet. Make a ₹1 UPI test payment or tap Simulate Payment Capture above.",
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

        item {
            ElevatedCard(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Learned Merchant Rules (${learnedRules.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                    if (learnedRules.isEmpty()) {
                        Text(
                            "No custom rules yet. Tap any expense to assign a category and remember it automatically.",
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
                        Text("Cloud Sync (Supabase)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                        if (supabaseConfigured && !editingConfig) {
                            TextButton(onClick = { editingConfig = true }) { Text("Edit URL/Key") }
                        }
                    }
                    if (!supabaseConfigured || editingConfig) {
                        Text(
                            "Paste your Supabase Project URL and Anon Key (same values used in Vercel) to sync with your web dashboard.",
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
        title = { Text("Categorize ${formatInr(expense.amount)}", fontWeight = FontWeight.Bold) },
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
                CategoryChipGrid(selected = category, onSelect = { category = it })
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
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(merchant, category, note, saveRule) }) { Text("Save") }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onDelete) { Text("Delete", color = CoralExpense) }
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
        title = { Text("Add Cash / Manual Expense", fontWeight = FontWeight.Bold) },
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
                    Text(errorMsg, color = CoralExpense, style = MaterialTheme.typography.bodySmall)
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
            }) { Text("Save") }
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
private data class MerchantSummary(val merchant: String, val total: Double, val count: Int, val category: String)
private data class DayBar(val label: String, val total: Double)
private data class DayGroup(val label: String, val total: Double, val items: List<ExpenseRecord>)

private fun bucketFor(tx: ExpenseRecord): WalletBucket {
    val method = tx.paymentMethod.lowercase(Locale.ROOT)
    val src = tx.source.lowercase(Locale.ROOT)
    return when {
        src == "cash" || src == "manual" || method == "cash" -> WalletBucket.CASH
        "card" in method || method == "net banking" || method == "bank" || src in setOf("card_alert", "bank_alert", "net_banking") -> WalletBucket.BANK
        method == "upi" || src == "notification" -> WalletBucket.UPI
        else -> WalletBucket.BANK
    }
}

private fun buildLast7Days(transactions: List<ExpenseRecord>): List<DayBar> {
    val cal = Calendar.getInstance()
    val keyFmt = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
    val lblFmt = SimpleDateFormat("EEE", Locale.getDefault())
    val totalsByDay = linkedMapOf<String, Pair<String, Double>>()

    cal.add(Calendar.DAY_OF_YEAR, -6)
    repeat(7) {
        val d = cal.time
        totalsByDay[keyFmt.format(d)] = lblFmt.format(d) to 0.0
        cal.add(Calendar.DAY_OF_YEAR, 1)
    }

    for (tx in transactions) {
        val key = keyFmt.format(Date(tx.occurredAtMs))
        val cur = totalsByDay[key] ?: continue
        totalsByDay[key] = cur.first to (cur.second + tx.amount)
    }
    return totalsByDay.values.map { DayBar(it.first, it.second) }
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
    val now = Calendar.getInstance()
    val todayKey = keyFmt.format(now.time)
    now.add(Calendar.DAY_OF_YEAR, -1)
    val yestKey = keyFmt.format(now.time)
    val targetKey = keyFmt.format(d)
    return when (targetKey) {
        todayKey -> "Today"
        yestKey -> "Yesterday"
        else -> SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(d)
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
