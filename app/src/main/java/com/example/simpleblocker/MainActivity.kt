package com.example.simpleblocker

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.icu.text.SimpleDateFormat
import android.icu.util.ULocale
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.util.Date

private val CONTACT_BLOCK_PERMISSIONS = arrayOf(
    Manifest.permission.READ_PHONE_STATE,
    Manifest.permission.READ_CALL_LOG,
    Manifest.permission.ANSWER_PHONE_CALLS
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    CallBlockerApp()
                }
            }
        }
    }
}

private fun hasScreeningRole(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
    val roleManager = context.getSystemService(RoleManager::class.java)
    return roleManager.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
}

private fun hasContactBlockPermissions(context: Context): Boolean {
    return CONTACT_BLOCK_PERMISSIONS.all { perm ->
        context.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
    }
}

private fun formatPersianDateTime(timestamp: Long): String {
    if (timestamp <= 0L) return ""
    val locale = ULocale("fa_IR@calendar=persian")
    val formatter = SimpleDateFormat("yyyy/MM/dd - HH:mm", locale)
    return formatter.format(Date(timestamp))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CallBlockerApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedTab by remember { mutableIntStateOf(0) }
    var isEnabled by remember { mutableStateOf(BlockerPrefs.isEnabled(context)) }
    var contacts by remember { mutableStateOf(BlockerPrefs.getContacts(context)) }
    var blockedLogs by remember { mutableStateOf(BlockerPrefs.getBlockedLogs(context)) }
    var isDefaultBlocker by remember { mutableStateOf(hasScreeningRole(context)) }
    var hasCallPermissions by remember { mutableStateOf(hasContactBlockPermissions(context)) }

    DisposableEffect(context) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            isEnabled = BlockerPrefs.isEnabled(context)
            contacts = BlockerPrefs.getContacts(context)
            blockedLogs = BlockerPrefs.getBlockedLogs(context)
        }
        BlockerPrefs.registerListener(context, listener)
        onDispose {
            BlockerPrefs.unregisterListener(context, listener)
        }
    }

    val roleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        isDefaultBlocker = hasScreeningRole(context)
    }

    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasCallPermissions = hasContactBlockPermissions(context)
    }

    val contactPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.data ?: return@rememberLauncherForActivityResult
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                    val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: "" else ""
                    val number = if (numIdx >= 0) cursor.getString(numIdx) ?: "" else ""
                    contacts = BlockerPrefs.addContact(context, name, number)
                }
            }
        }
    }

    val vcfPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                val result = context.contentResolver.openInputStream(uri)?.use { stream ->
                    BlockerPrefs.importFromVcf(context, stream)
                }
                if (result != null) {
                    contacts = result.first
                    val addedCount = result.second
                    scope.launch {
                        val msg = if (addedCount > 0) {
                            "$addedCount شماره جدید با موفقیت اضافه شد"
                        } else {
                            "شماره جدیدی در این فایل پیدا نشد"
                        }
                        snackbarHostState.showSnackbar(msg)
                    }
                }
            } catch (e: Exception) {
                scope.launch {
                    snackbarHostState.showSnackbar("خطا در خواندن فایل VCF")
                }
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (selectedTab == 0) "مسدودساز تماس" else "تاریخچه مسدودشده‌ها",
                        fontWeight = FontWeight.Bold
                    )
                },
                actions = {
                    if (selectedTab == 0) {
                        TextButton(
                            onClick = {
                                vcfPickerLauncher.launch(arrayOf("*/*"))
                            }
                        ) {
                            Text("ورود VCF")
                        }
                    } else if (selectedTab == 1 && blockedLogs.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                BlockerPrefs.clearBlockedLogs(context)
                                blockedLogs = emptyList()
                            }
                        ) {
                            Text("پاک کردن همه", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Person, contentDescription = "مخاطبین مجاز") },
                    label = { Text("مخاطبین مجاز") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = {
                        selectedTab = 1
                        blockedLogs = BlockerPrefs.getBlockedLogs(context)
                    },
                    icon = { Icon(Icons.Default.Call, contentDescription = "مسدودشده‌ها") },
                    label = { Text("مسدودشده‌ها (${blockedLogs.size})") }
                )
            }
        },
        floatingActionButton = {
            if (selectedTab == 0) {
                ExtendedFloatingActionButton(
                    onClick = {
                        val intent = Intent(
                            Intent.ACTION_PICK,
                            ContactsContract.CommonDataKinds.Phone.CONTENT_URI
                        )
                        contactPickerLauncher.launch(intent)
                    },
                    icon = { Icon(Icons.Default.Add, contentDescription = "افزودن مخاطب") },
                    text = { Text("افزودن مخاطب") }
                )
            }
        }
    ) { innerPadding ->
        if (selectedTab == 0) {
            AllowedContactsTab(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(16.dp),
                isDefaultBlocker = isDefaultBlocker,
                hasCallPermissions = hasCallPermissions,
                isEnabled = isEnabled,
                contacts = contacts,
                onRequestRole = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val roleManager = context.getSystemService(RoleManager::class.java)
                        if (roleManager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
                            roleLauncher.launch(
                                roleManager.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)
                            )
                        }
                    }
                },
                onRequestCallPermissions = {
                    permissionsLauncher.launch(CONTACT_BLOCK_PERMISSIONS)
                },
                onToggleEnabled = { checked ->
                    isEnabled = checked
                    BlockerPrefs.setEnabled(context, checked)
                },
                onRemoveContact = { normalized ->
                    contacts = BlockerPrefs.removeContact(context, normalized)
                }
            )
        } else {
            BlockedLogsTab(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(16.dp),
                logs = blockedLogs,
                onAllowNumber = { number ->
                    contacts = BlockerPrefs.addContact(context, number, number)
                    scope.launch {
                        snackbarHostState.showSnackbar("شماره به لیست مجاز اضافه شد")
                    }
                },
                onDeleteLog = { id ->
                    blockedLogs = BlockerPrefs.removeBlockedLog(context, id)
                }
            )
        }
    }
}

@Composable
private fun AllowedContactsTab(
    modifier: Modifier = Modifier,
    isDefaultBlocker: Boolean,
    hasCallPermissions: Boolean,
    isEnabled: Boolean,
    contacts: List<AllowedContact>,
    onRequestRole: () -> Unit,
    onRequestCallPermissions: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onRemoveContact: (String) -> Unit
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!isDefaultBlocker && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "۱. مجوز فیلتر تماس ناشناس فعال نیست",
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Button(onClick = onRequestRole) {
                        Text("فعال‌سازی فیلتر تماس")
                    }
                }
            }
        }

        if (!hasCallPermissions) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "مجوز مسدودسازی مخاطبین گوشی فعال نیست",
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Text(
                        text = "برای اینکه تماسِ مخاطبین ذخیره‌شده (به‌جز لیست مجاز) هم مسدود شود، این مجوز را تایید کنید.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Button(onClick = onRequestCallPermissions) {
                        Text("فعال‌سازی مجوز مخاطبین")
                    }
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (isEnabled) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                }
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isEnabled) "مسدودسازی فعال است" else "مسدودسازی خاموش است",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (isEnabled) {
                            "فقط ${contacts.size} مخاطب زیر می‌توانند تماس بگیرند."
                        } else {
                            "همه تماس‌های ورودی مجاز هستند."
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Switch(checked = isEnabled, onCheckedChange = onToggleEnabled)
            }
        }

        Text(
            text = "مخاطبین مجاز (${contacts.size} نفر)",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )

        if (contacts.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "هنوز مخاطبی اضافه نشده است.\nاز دکمه «افزودن مخاطب» یا «ورود VCF» استفاده کنید.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 80.dp)
            ) {
                items(contacts, key = { it.normalizedNumber }) { contact ->
                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = contact.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "\u200E${contact.rawNumber}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { onRemoveContact(contact.normalizedNumber) }) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "حذف مخاطب",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BlockedLogsTab(
    modifier: Modifier = Modifier,
    logs: List<BlockedCallLog>,
    onAllowNumber: (String) -> Unit,
    onDeleteLog: (String) -> Unit
) {
    if (logs.isEmpty()) {
        Box(
            modifier = modifier,
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "هنوز هیچ تماسی مسدود نشده است.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {
        LazyColumn(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(logs, key = { it.id }) { log ->
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "\u200E${log.number}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = formatPersianDateTime(log.timestamp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row {
                            if (log.number != "شماره مخفی") {
                                IconButton(onClick = { onAllowNumber(log.number) }) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = "افزودن به لیست مجاز",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            IconButton(onClick = { onDeleteLog(log.id) }) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "حذف از تاریخچه",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
