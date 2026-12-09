package com.fairshare.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import android.content.Intent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PersonRemove
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.fairshare.data.ExpenseDetails
import com.fairshare.data.db.ExpenseListRow
import com.fairshare.data.db.MemberBalance
import com.fairshare.data.db.UserEntity
import com.fairshare.data.model.Money
import com.fairshare.ui.components.PersonAvatar
import com.fairshare.ui.components.AppFilterChip
import com.fairshare.ui.components.BackHeader
import com.fairshare.ui.components.BalanceAmount
import com.fairshare.ui.components.ConfirmDialog
import com.fairshare.ui.components.EmptyHint
import com.fairshare.ui.components.IconTile
import com.fairshare.ui.components.LetterAvatar
import com.fairshare.ui.components.TextInputDialog
import com.fairshare.data.model.InviteCodes
import com.fairshare.data.model.ItemCategory
import com.fairshare.ui.components.avatarColorsFor
import com.fairshare.ui.components.categoryAvatarColors
import com.fairshare.ui.components.categoryIcon
import com.fairshare.ui.components.categoryLabel
import com.fairshare.ui.components.dayLabel
import androidx.compose.material.icons.outlined.Payments
import com.fairshare.ui.components.initialOf
import com.fairshare.ui.components.monthShortName
import com.fairshare.ui.components.monthTitle
import com.fairshare.ui.components.plural
import com.fairshare.ui.theme.FairShareTheme
import com.fairshare.ui.theme.Negative
import com.fairshare.ui.theme.Positive
import com.fairshare.ui.viewmodel.AppViewModelProvider
import com.fairshare.ui.viewmodel.GroupUiState
import com.fairshare.ui.viewmodel.GroupViewModel
import com.fairshare.ui.viewmodel.TransferRow
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun GrupaScreen(
    onBack: () -> Unit = {},
    onSettle: () -> Unit = {},
    onOpenStats: (groupId: Long) -> Unit = {},
    viewModel: GroupViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val refreshing by viewModel.manualSync.refreshing.collectAsStateWithLifecycle()
    val syncError by viewModel.manualSync.error.collectAsStateWithLifecycle()
    var showAddMember by rememberSaveable { mutableStateOf(false) }
    var expenseToDelete by rememberSaveable { mutableStateOf<Long?>(null) }
    var expenseDetails by rememberSaveable { mutableStateOf<Long?>(null) }
    var showRename by rememberSaveable { mutableStateOf(false) }
    var showCode by rememberSaveable { mutableStateOf(false) }
    var memberMenu by rememberSaveable { mutableStateOf<Long?>(null) }
    var memberToRename by rememberSaveable { mutableStateOf<Long?>(null) }
    var memberToRemove by rememberSaveable { mutableStateOf<Long?>(null) }

    // Left the group, or someone took me out of it (the sync then deletes it here)
    LaunchedEffect(state.gone) {
        if (state.gone) onBack()
    }

    GrupaContent(
        state = state,
        groupId = viewModel.groupId,
        onBack = onBack,
        onSettle = onSettle,
        onOpenStats = { onOpenStats(viewModel.groupId) },
        onAddMember = { showAddMember = true },
        onExpenseClick = { expenseDetails = it },
        onRename = { showRename = true },
        onShowCode = { showCode = true },
        onToggleArchive = { viewModel.setArchived(!state.archived) },
        onMemberClick = { memberMenu = it },
        onLeave = { memberToRemove = state.members.firstOrNull { it.isMe }?.userId },
        refreshing = refreshing,
        syncError = syncError,
        onRefresh = viewModel.manualSync::refresh,
    )

    memberMenu?.let { userId ->
        val member = state.members.firstOrNull { it.userId == userId }
        if (member == null) {
            memberMenu = null
        } else {
            MemberDialog(
                member = member,
                onDismiss = { memberMenu = null },
                onRename = {
                    memberMenu = null
                    memberToRename = userId
                },
                onRemove = {
                    memberMenu = null
                    memberToRemove = userId
                },
            )
        }
    }

    memberToRename?.let { userId ->
        val member = state.members.firstOrNull { it.userId == userId }
        if (member == null) {
            memberToRename = null
        } else {
            TextInputDialog(
                title = if (member.isMe) "Twoje imię" else "Imię osoby",
                label = "Imię",
                confirmLabel = "Zapisz",
                initialValue = member.name,
                onDismiss = { memberToRename = null },
                onConfirm = { name -> viewModel.renameMember(member, name) },
            )
        }
    }

    memberToRemove?.let { userId ->
        val member = state.members.firstOrNull { it.userId == userId }
        if (member == null) {
            memberToRemove = null
        } else {
            RemoveMemberDialog(
                member = member,
                onDismiss = { memberToRemove = null },
                onConfirm = {
                    memberToRemove = null
                    viewModel.removeMember(userId)
                },
            )
        }
    }

    if (showRename) {
        TextInputDialog(
            title = "Nazwa grupy",
            label = "Nazwa",
            confirmLabel = "Zapisz",
            initialValue = state.name,
            onDismiss = { showRename = false },
            onConfirm = viewModel::rename,
        )
    }

    if (showCode) {
        GroupCodeDialog(code = state.inviteCode, groupName = state.name, onDismiss = { showCode = false })
    }

    expenseDetails?.let { expenseId ->
        val expense = state.expenses.firstOrNull { it.id == expenseId }
        if (expense == null) {
            expenseDetails = null
        } else {
            ExpenseDetailsDialog(
                expense = expense,
                loadDetails = { viewModel.expenseDetails(expenseId) },
                onDismiss = { expenseDetails = null },
                onDelete = {
                    expenseDetails = null
                    expenseToDelete = expenseId
                },
            )
        }
    }

    if (showAddMember) {
        AddMemberDialog(
            contacts = state.contacts,
            onDismiss = { showAddMember = false },
            onAddName = viewModel::addMemberByName,
            onAddContact = viewModel::addContact,
        )
    }

    expenseToDelete?.let { expenseId ->
        val title = state.expenses.firstOrNull { it.id == expenseId }?.description ?: "wydatek"
        ConfirmDialog(
            title = "Usunąć wpis?",
            message = "„$title” zniknie z grupy, a salda i statystyki zostaną przeliczone.",
            confirmLabel = "Usuń",
            onDismiss = { expenseToDelete = null },
            onConfirm = { viewModel.deleteExpense(expenseId) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GrupaContent(
    state: GroupUiState,
    groupId: Long = 0L,
    onBack: () -> Unit = {},
    onSettle: () -> Unit = {},
    onOpenStats: () -> Unit = {},
    onAddMember: () -> Unit = {},
    onExpenseClick: (Long) -> Unit = {},
    onRename: () -> Unit = {},
    onShowCode: () -> Unit = {},
    onToggleArchive: () -> Unit = {},
    onMemberClick: (userId: Long) -> Unit = {},
    onLeave: () -> Unit = {},
    refreshing: Boolean = false,
    syncError: String? = null,
    onRefresh: () -> Unit = {},
) {
    var showMembers by rememberSaveable { mutableStateOf(true) }
    var menuOpen by remember { mutableStateOf(false) }

    // Searching and filtering the expenses (only on this screen, nothing is saved)
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var personFilter by rememberSaveable { mutableStateOf<Long?>(null) }
    var categoryFilter by rememberSaveable { mutableStateOf<String?>(null) }
    val text = query.trim()
    val person = personFilter
    val category = categoryFilter
    val filtering = searching && (text.isNotEmpty() || person != null || category != null)
    val shown = if (!filtering) {
        state.expenses
    } else {
        state.expenses.filter { expense ->
            (text.isEmpty() || expense.description.contains(text, ignoreCase = true)) &&
                // the person paid it or has a share in it
                (person == null || expense.payerId == person || person.toString() in expense.shareUserIds.orEmpty().split(',')) &&
                (category == null || expense.category == category)
        }
    }

    // Pull down: sync now instead of waiting for the next automatic sync
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
        ) {
            BackHeader(state.name, onBack) {
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "Opcje grupy")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Zmień nazwę") },
                            onClick = {
                                menuOpen = false
                                onRename()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Kod grupy") },
                            onClick = {
                                menuOpen = false
                                onShowCode()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(if (state.archived) "Przywróć z archiwum" else "Archiwizuj") },
                            onClick = {
                                menuOpen = false
                                onToggleArchive()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Opuść grupę", color = MaterialTheme.colorScheme.error) },
                            onClick = {
                                menuOpen = false
                                onLeave()
                            },
                        )
                    }
                }
            }
            syncError?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
                )
            }
            if (state.archived) {
                Text(
                    "Ta grupa jest zarchiwizowana. Przywróć ją, żeby dodawać wydatki.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
                )
            }

            Row(
                modifier = Modifier.padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconTile(
                    Icons.Outlined.Group,
                    MaterialTheme.colorScheme.primaryContainer,
                    MaterialTheme.colorScheme.onPrimaryContainer,
                    size = 56.dp,
                    shape = RoundedCornerShape(16.dp),
                )
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(
                        plural(state.members.size, "osoba", "osoby", "osób"),
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val balance = state.myBalance
                    Text(
                        when {
                            balance > 0 -> "Grupa jest ci winna"
                            balance < 0 -> "Jesteś winien grupie"
                            else -> "Twoje saldo w grupie"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Text(
                        Money.format(kotlin.math.abs(balance)),
                        fontSize = 32.sp,
                        lineHeight = 36.sp,
                        fontWeight = FontWeight.Medium,
                        color = when {
                            balance > 0 -> Positive
                            balance < 0 -> Negative
                            else -> MaterialTheme.colorScheme.onBackground
                        },
                    )
                }
            }

            Row(
                modifier = Modifier.padding(top = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val buttonPadding = PaddingValues(horizontal = 8.dp)
                FilledTonalButton(
                    onClick = onSettle,
                    modifier = Modifier.weight(1f).height(44.dp),
                    contentPadding = buttonPadding,
                ) { Text("Rozlicz się") }
                OutlinedButton(
                    onClick = { showMembers = !showMembers },
                    modifier = Modifier.weight(1f).height(44.dp),
                    contentPadding = buttonPadding,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary),
                ) { Text("Salda") }
                OutlinedButton(
                    onClick = onOpenStats,
                    modifier = Modifier.weight(1f).height(44.dp),
                    contentPadding = buttonPadding,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary),
                ) { Text("Statystyki") }
            }

            // ---- Members and their balances ----
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Członkowie",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onAddMember) {
                    Icon(Icons.Outlined.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Dodaj osobę")
                }
            }
            if (showMembers) {
                state.members.forEach { member -> MemberRow(member, onClick = { onMemberClick(member.userId) }) }
                if (state.transfers.isNotEmpty()) {
                    Text(
                        "Kto komu oddaje",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                    )
                    state.transfers.forEach { TransferLine(it) }
                    if (state.members.size > 2) {
                        Text(
                            "Długi są uproszczone: jak najmniej przelewów, a na koniec każdy wychodzi na zero.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
            if (state.loaded && state.members.size <= 1) {
                EmptyHint("Dodaj znajomych, żeby dzielić z nimi wydatki.")
            }

            // ---- Expenses by month, with search ----
            if (state.expenses.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Wydatki",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = {
                        searching = !searching
                        if (!searching) {
                            query = ""
                            personFilter = null
                            categoryFilter = null
                        }
                    }) {
                        Icon(
                            if (searching) Icons.Outlined.Close else Icons.Outlined.Search,
                            contentDescription = if (searching) "Zamknij wyszukiwanie" else "Szukaj wydatków",
                        )
                    }
                }
            }
            if (searching) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Szukaj w opisach") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.members.forEach { member ->
                        AppFilterChip(
                            label = if (member.isMe) "Ty" else member.name,
                            selected = person == member.userId,
                            onClick = { personFilter = if (person == member.userId) null else member.userId },
                        )
                    }
                }
                val categories = state.expenses.mapNotNull { it.category }.distinct()
                if (categories.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        categories.forEach { key ->
                            AppFilterChip(
                                label = categoryLabel(key),
                                selected = category == key,
                                onClick = { categoryFilter = if (category == key) null else key },
                            )
                        }
                    }
                }
                if (filtering) {
                    Text(
                        if (shown.isEmpty()) "Nic nie pasuje." else "Znaleziono: " + plural(shown.size, "wpis", "wpisy", "wpisów"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
            if (state.loaded && state.expenses.isEmpty()) {
                Text(
                    monthTitle(YearMonth.now()),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 20.dp),
                )
                EmptyHint("Brak wydatków w tej grupie.")
            }
            shown
                .groupBy { YearMonth.from(LocalDate.ofEpochDay(it.date)) }
                .forEach { (month, monthExpenses) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 20.dp, bottom = 4.dp),
                    ) {
                        Text(
                            monthTitle(month),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            // repayments move money between people, they are not spending
                            Money.format(monthExpenses.filter { !it.isSettlement }.sumOf { it.amount }),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    monthExpenses.forEach { expense -> ExpenseRow(expense, onClick = { onExpenseClick(expense.id) }) }
                }
        }
    }
}

/** "Ania → Bartek  25,00 zł": one repayment of the group's simplified plan; my own ones in color. */
@Composable
private fun TransferLine(transfer: TransferRow) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            (if (transfer.fromIsMe) "Ty" else transfer.fromName) + " → " + (if (transfer.toIsMe) "Ty" else transfer.toName),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            Money.format(transfer.amount),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = when {
                transfer.fromIsMe -> Negative
                transfer.toIsMe -> Positive
                else -> MaterialTheme.colorScheme.onBackground
            },
        )
    }
}

/** What can be done with one member: rename (me, or someone without an account) and remove them / leave. */
@Composable
private fun MemberDialog(member: MemberBalance, onDismiss: () -> Unit, onRename: () -> Unit, onRemove: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (member.isMe) "${member.name} (ty)" else member.name) },
        text = {
            Column {
                Text(
                    when {
                        member.balance > 0 -> "Na plusie w tej grupie: ${Money.format(member.balance)}"
                        member.balance < 0 -> "Na minusie w tej grupie: ${Money.format(-member.balance)}"
                        else -> "Rozliczony w tej grupie"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!member.isMe && !member.hasAccount) {
                    Text(
                        "Nie ma jeszcze konta: po założeniu dołączy kodem grupy i wybierze siebie z listy.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))
                // people with an account set their name themselves
                if (member.isMe || !member.hasAccount) {
                    MemberAction(Icons.Outlined.Edit, "Zmień imię", onRename)
                }
                MemberAction(
                    if (member.isMe) Icons.AutoMirrored.Outlined.Logout else Icons.Outlined.PersonRemove,
                    if (member.isMe) "Opuść grupę" else "Usuń z grupy",
                    onRemove,
                    MaterialTheme.colorScheme.error,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Zamknij") } },
    )
}

@Composable
private fun MemberAction(icon: ImageVector, label: String, onClick: () -> Unit, color: Color = MaterialTheme.colorScheme.primary) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, contentDescription = null, tint = color)
        Text(label, style = MaterialTheme.typography.bodyLarge, color = color)
    }
}

/** One member with their balance; tapping opens removing them (or leaving, on my own row). */
@Composable
private fun MemberRow(member: MemberBalance, onClick: () -> Unit = {}) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PersonAvatar(member.name, member.userId, size = 36.dp)
        Spacer(Modifier.width(16.dp))
        Text(
            if (member.isMe && !member.name.equals("Ty", ignoreCase = true)) "${member.name} (ty)" else member.name,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        when {
            member.balance > 0 -> BalanceAmount("na plusie", Money.format(member.balance), positive = true)
            member.balance < 0 -> BalanceAmount("na minusie", Money.format(-member.balance), positive = false)
            else -> Text(
                "rozliczony",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ExpenseRow(expense: ExpenseListRow, onClick: () -> Unit) {
    val date = LocalDate.ofEpochDay(expense.date)
    val colors = categoryAvatarColors(expense.category)
    val waiting = expense.isSettlement && expense.awaitingUserId != null
    val subtitle = when {
        waiting -> "Spłata · ${Money.format(expense.amount)} · " +
            if (expense.awaitingIsMe) "czeka na Twoje potwierdzenie" else "czeka na: ${expense.awaitingName.orEmpty()}"
        expense.isSettlement -> "Spłata · ${Money.format(expense.amount)}"
        expense.payerIsMe -> "Płaciłeś · ${Money.format(expense.amount)}"
        else -> "Płacił(a) ${expense.payerName} · ${Money.format(expense.amount)}"
    } + if (expense.itemCount > 0) " · ${expense.itemCount} poz." else ""
    val lentByMe = expense.amount - expense.myShare

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.width(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(monthShortName(date), fontSize = 11.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(date.dayOfMonth.toString(), fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
        }
        IconTile(
            if (expense.isSettlement) Icons.Outlined.Payments else categoryIcon(expense.category),
            colors.container,
            colors.content,
            size = 40.dp,
            shape = RoundedCornerShape(20.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(expense.description, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            Text(subtitle, fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        when {
            // not counted until the other side confirms it
            waiting -> Text(
                "niepotwierdzona",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // A repayment: I paid someone back (I was the payer) or someone paid me back
            expense.isSettlement && expense.payerIsMe -> BalanceAmount("spłaciłeś", Money.format(expense.amount), positive = true)
            expense.isSettlement && expense.myShare > 0 -> BalanceAmount("spłacono ci", Money.format(expense.amount), positive = false)
            expense.isSettlement -> Text(
                "nie dotyczy",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            expense.payerIsMe && lentByMe > 0 -> BalanceAmount("pożyczyłeś", Money.format(lentByMe), positive = true)
            !expense.payerIsMe && expense.myShare > 0 -> BalanceAmount("pożyczono ci", Money.format(expense.myShare), positive = false)
            else -> Text(
                "nie dotyczy",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Details of one expense with the option to delete it: who owes how much and, for an expense split by receipt
 * items, the items with the people who share each. [loadDetails] reads that part when the dialog opens.
 */
@Composable
private fun ExpenseDetailsDialog(
    expense: ExpenseListRow,
    loadDetails: suspend () -> ExpenseDetails,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
) {
    val details by produceState<ExpenseDetails?>(null, expense.id) { value = loadDetails() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(expense.description) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                DetailLine("Kwota", Money.format(expense.amount))
                DetailLine("Data", dayLabel(LocalDate.ofEpochDay(expense.date)))
                DetailLine("Płacił(a)", if (expense.payerIsMe) "Ty" else expense.payerName)
                if (expense.isSettlement && expense.awaitingUserId != null) {
                    DetailLine("Status", if (expense.awaitingIsMe) "czeka na Ciebie" else "czeka na: ${expense.awaitingName.orEmpty()}")
                    Text(
                        if (expense.awaitingIsMe) {
                            "Potwierdź albo odrzuć ją na Pulpicie lub w „Rozlicz się”. Do tego czasu nie zmienia sald."
                        } else {
                            "Nie zmienia sald, dopóki druga osoba jej nie potwierdzi."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!expense.isSettlement) {
                    DetailLine("Kategoria", categoryLabel(expense.category))
                    DetailLine("Uczestnicy", plural(expense.participantCount, "osoba", "osoby", "osób"))
                    DetailLine("Twój udział", Money.format(expense.myShare))

                    val shares = details?.shares.orEmpty()
                    val items = details?.items.orEmpty()
                    if (shares.isNotEmpty()) {
                        DetailHeader(if (items.isEmpty()) "Podział" else "Podział po pozycjach")
                        shares.forEach { share ->
                            val name = if (share.isMe) "Ty" else share.name
                            DetailLine(
                                if (share.itemCount > 0) "$name · ${share.itemCount} poz." else name,
                                Money.format(share.amount),
                            )
                        }
                    }
                    if (items.isNotEmpty()) {
                        DetailHeader("Pozycje (${items.size})")
                        items.forEach { item ->
                            Column {
                                DetailLine(item.name, Money.format(item.price))
                                Text(
                                    listOfNotNull(ItemCategory.labelOf(item.category), item.sharedBy).joinToString(" · ") +
                                        if (item.myAmount != 0L && item.sharerCount > 1) " · twoja część ${Money.format(item.myAmount)}" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Zamknij") } },
        dismissButton = {
            TextButton(onClick = onDelete) { Text("Usuń", color = MaterialTheme.colorScheme.error) }
        },
    )
}

/**
 * Removing [member] from the group, or leaving it when that is me. Only with a zero balance in the group, so the
 * others' balances do not change; otherwise the dialog says to settle up first.
 */
@Composable
private fun RemoveMemberDialog(member: MemberBalance, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val settled = member.balance == 0L
    val balance = Money.format(kotlin.math.abs(member.balance)) + if (member.balance > 0) " na plusie" else " na minusie"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (member.isMe) "Opuścić grupę?" else "Usunąć z grupy: ${member.name}?") },
        text = {
            Text(
                when {
                    !settled && member.isMe ->
                        "Masz w tej grupie saldo $balance. Najpierw się rozliczcie (Rozlicz się), potem możesz wyjść z grupy."
                    !settled ->
                        "${member.name} ma w tej grupie saldo $balance. Najpierw się rozliczcie, potem można tę osobę usunąć."
                    member.isMe ->
                        "Grupa zniknie z tego telefonu, a Twoje dotychczasowe wydatki zostaną w niej u pozostałych. " +
                            "Wrócić możesz kodem grupy."
                    else ->
                        "Dotychczasowe wydatki tej osoby zostaną w historii grupy, salda się nie zmienią. " +
                            "Osoba z kontem może wrócić kodem grupy."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            if (settled) {
                TextButton(onClick = onConfirm) {
                    Text(if (member.isMe) "Opuść" else "Usuń", color = MaterialTheme.colorScheme.error)
                }
            } else {
                TextButton(onClick = onDismiss) { Text("OK") }
            }
        },
        dismissButton = {
            if (settled) TextButton(onClick = onDismiss) { Text("Anuluj") }
        },
    )
}

@Composable
private fun DetailHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 10.dp),
    )
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

/**
 * Invite code of the group, e.g. "K7MQ-2XPA". It is typed (or the whole shared message pasted) in "Dołącz z kodu"
 * on the Grupy tab. "Udostępnij" sends it through Messenger, SMS, e-mail...
 */
@Composable
private fun GroupCodeDialog(code: String?, groupName: String, onDismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Zaproś do grupy") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(code?.let(InviteCodes::format) ?: "Kod pojawi się po synchronizacji", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "Wyślij kod znajomemu. Po założeniu konta w Fair Share wpisuje go w Grupy → Dołącz z kodu " +
                        "(albo wkleja całą wiadomość) i widzi te same wydatki. Jeśli był dodany wcześniej z imienia, " +
                        "przy dołączaniu wybiera siebie z listy i dotychczasowe wydatki przechodzą na jego konto.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Zamknij") } },
        dismissButton = {
            if (code != null) {
                Row {
                    TextButton(onClick = { clipboard.setText(AnnotatedString(InviteCodes.format(code))) }) { Text("Kopiuj") }
                    TextButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, InviteCodes.shareText(groupName, code))
                        }
                        context.startActivity(Intent.createChooser(send, "Wyślij kod grupy"))
                    }) { Text("Udostępnij") }
                }
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddMemberDialog(
    contacts: List<UserEntity>,
    onDismiss: () -> Unit,
    onAddName: (String) -> Unit,
    onAddContact: (Long) -> Unit,
) {
    TextInputDialog(
        title = "Dodaj osobę",
        label = "Imię",
        confirmLabel = "Dodaj",
        onDismiss = onDismiss,
        onConfirm = onAddName,
    ) {
        if (contacts.isNotEmpty()) {
            Text(
                "Albo wybierz z innych grup:",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                contacts.forEach { contact ->
                    AssistChip(
                        onClick = {
                            onAddContact(contact.id)
                            onDismiss()
                        },
                        label = { Text(contact.name) },
                    )
                }
            }
        }
    }
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
private fun GrupaPreview() {
    val today = LocalDate.now().toEpochDay()
    FairShareTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            GrupaContent(
                GroupUiState(
                    loaded = true,
                    name = "Mieszkanie",
                    members = listOf(
                        MemberBalance(1, "Ty", isMe = true, balance = 8_000),
                        MemberBalance(2, "Ania", isMe = false, balance = -4_000),
                        MemberBalance(3, "Bartek", isMe = false, balance = -4_000),
                    ),
                    expenses = listOf(
                        ExpenseListRow(1, "Zakupy Biedronka", "GROCERIES", 12_000, today, 1, "Ty", true, 4_000, 3),
                    ),
                )
            )
        }
    }
}
