package com.fairshare.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fairshare.data.AppSettings
import com.fairshare.data.FairShareRepository
import com.fairshare.data.PendingSettlement
import com.fairshare.data.ai.AiClient
import com.fairshare.data.ai.Insights
import com.fairshare.data.db.ActivityItem
import com.fairshare.data.db.CategoryTotal
import com.fairshare.data.db.GroupSummary
import com.fairshare.data.db.PersonBalance
import com.fairshare.data.db.SettlementLine
import com.fairshare.data.db.UserEntity
import com.fairshare.data.model.Money
import com.fairshare.data.sync.Session
import com.fairshare.data.sync.SyncManager
import com.fairshare.ui.ProfilePhotos
import com.fairshare.ui.components.monthShortName
import com.fairshare.ui.notifyIfEnabled
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

data class DashboardUiState(
    val people: List<PersonBalance> = emptyList(),
    val month: YearMonth = YearMonth.now(),
    val categories: List<CategoryTotal> = emptyList(),
    /** Repayments the others recorded and I have to confirm or reject. */
    val toConfirm: List<PendingSettlement> = emptyList(),
) {
    val owedToMe: Long get() = people.sumOf { it.balance.coerceAtLeast(0) }
    val iOwe: Long get() = people.sumOf { (-it.balance).coerceAtLeast(0) }
    val net: Long get() = owedToMe - iOwe
    val monthShare: Long get() = categories.sumOf { it.total }
}

class DashboardViewModel(private val repository: FairShareRepository) : ViewModel() {
    private val month = YearMonth.now()

    val state: StateFlow<DashboardUiState> = combine(
        repository.personBalances,
        repository.observeMyCategoryTotals(month),
        repository.pendingSettlements,
    ) { people, categories, pending ->
        DashboardUiState(people = people, month = month, categories = categories, toConfirm = pending.filter { it.awaitsMe })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DashboardUiState(month = month))

    fun confirm(item: PendingSettlement) {
        viewModelScope.launch { repository.confirmSettlement(item.row.expenseId) }
    }

    fun reject(item: PendingSettlement) {
        viewModelScope.launch { repository.rejectSettlement(item.row.expenseId) }
    }
}

class ProfileViewModel(
    private val app: Application,
    private val repository: FairShareRepository,
    val settings: AppSettings,
    private val sync: SyncManager,
) : ViewModel() {
    val account: StateFlow<Session.Account?> = sync.account
    val syncStatus: StateFlow<SyncManager.Status> = sync.status
    val pendingChanges: StateFlow<Int> = sync.pendingCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val me: StateFlow<UserEntity?> = repository.me
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun rename(name: String) {
        viewModelScope.launch { repository.renameMe(name) }
    }

    fun updatePaymentDetails(details: String) {
        viewModelScope.launch { repository.updatePaymentDetails(details) }
    }

    fun updateCurrency(currency: String) {
        viewModelScope.launch {
            // MainActivity shows the amounts in it as soon as the profile changes
            repository.updateCurrency(currency)
        }
    }

    /** Saves a picture from the gallery or from the camera as the profile photo. */
    fun savePhoto(uri: Uri, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            try {
                val stored = withContext(Dispatchers.IO) { ProfilePhotos.save(app, uri) }
                repository.updatePhotoUri(stored)
            } catch (e: Exception) {
                onError(e.message ?: "Nie udało się zapisać zdjęcia")
            }
        }
    }

    fun removePhoto() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { ProfilePhotos.delete(app) }
            repository.updatePhotoUri(null)
        }
    }

    /** Empty file the camera app can write the new profile photo into (shared through FileProvider). */
    fun newCameraUri(): Uri {
        val dir = File(app.cacheDir, "avatars").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "avatar_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
    }

    fun setTheme(mode: String) = settings.setTheme(mode)

    fun setNotifications(enabled: Boolean) = settings.setNotifications(enabled)

    fun addCustomCategory(name: String) = settings.addCustomCategory(name)

    fun removeCustomCategory(name: String) = settings.removeCustomCategory(name)

    fun syncNow() {
        sync.requestSync()
    }

    /** [onDone] gets null when the password was changed, otherwise what went wrong. */
    fun changePassword(current: String, new: String, onDone: (String?) -> Unit) {
        viewModelScope.launch {
            onDone(
                try {
                    sync.changePassword(current, new)
                    null
                } catch (e: Exception) {
                    e.toUserMessage()
                }
            )
        }
    }

    /** Deletes the account on the server and its data here; the app goes back to the login screen. */
    fun deleteAccount(password: String, onError: (String) -> Unit) {
        viewModelScope.launch {
            try {
                sync.deleteAccount(password)
                settings.resetData()
                withContext(Dispatchers.IO) { ProfilePhotos.delete(app) }
            } catch (e: Exception) {
                onError(e.toUserMessage())
            }
        }
    }

    /** Removes the account's data from this phone (it stays on the server); the app goes back to the login screen. */
    fun logout() {
        viewModelScope.launch {
            sync.logout()
            settings.resetData()
            withContext(Dispatchers.IO) { ProfilePhotos.delete(app) }
        }
    }

    fun exportCsv(onError: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val csv = repository.buildExpensesCsv()
                val uri = withContext(Dispatchers.IO) {
                    val dir = File(app.cacheDir, "exports").apply { mkdirs() }
                    val file = File(dir, "fairshare.csv")
                    file.writeText(csv)
                    FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
                }
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/csv"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "Fair Share — wydatki")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                app.startActivity(Intent.createChooser(share, "Eksport CSV").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                onError(e.message ?: "Nie udało się wyeksportować danych")
            }
        }
    }
}

class RozliczViewModel(
    private val app: Application,
    private val repository: FairShareRepository,
    private val settings: AppSettings,
) : ViewModel() {
    val me: StateFlow<UserEntity?> = repository.me
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val lines: StateFlow<List<SettlementLine>> = repository.settlementLines
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Repayments waiting for confirmation: mine to answer and the ones I recorded. */
    val pending: StateFlow<List<PendingSettlement>> = repository.pendingSettlements
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Records a full or partial repayment; with someone who has an account it waits for their confirmation.
     * [onError] gets a message the screen can show.
     */
    fun settle(line: SettlementLine, amountGrosze: Long, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            try {
                val waiting = repository.settleUp(line.groupId, line.userId, amountGrosze)
                val title = when {
                    waiting -> "Spłata czeka na potwierdzenie"
                    line.balance < 0 -> "Spłata zapisana"
                    else -> "Rozliczenie zapisane"
                }
                val text = if (waiting) "${line.name} musi potwierdzić ${Money.format(amountGrosze)}" else "${line.name} · ${Money.format(amountGrosze)}"
                app.notifyIfEnabled(settings, title, text)
            } catch (e: IllegalArgumentException) {
                onError(e.message ?: "Nie udało się zapisać spłaty")
            }
        }
    }

    fun confirm(item: PendingSettlement) {
        viewModelScope.launch { repository.confirmSettlement(item.row.expenseId) }
    }

    fun reject(item: PendingSettlement) {
        viewModelScope.launch { repository.rejectSettlement(item.row.expenseId) }
    }

    /** Takes back a repayment I recorded that the other side has not confirmed yet. */
    fun cancel(item: PendingSettlement) {
        viewModelScope.launch { repository.deleteExpense(item.row.expenseId) }
    }

    /** Only for people without an account (the screen does not offer it for the others). */
    fun savePaymentDetails(userId: Long, details: String) {
        viewModelScope.launch { repository.updatePersonPaymentDetails(userId, details) }
    }
}

enum class SpendScope { MY_SHARE, ALL }

data class StatystykiUiState(
    val month: YearMonth = YearMonth.now(),
    val monthTotal: Long = 0L,
    val categories: List<CategoryTotal> = emptyList(),
    val monthlyHistory: List<Pair<String, Long>> = emptyList(),
    val groups: List<GroupSummary> = emptyList(),
    val selectedGroupId: Long = -1L,
    val scopeMine: Boolean = true,
    val budgetGrosze: Long = 0L,
)

@OptIn(ExperimentalCoroutinesApi::class)
class StatystykiViewModel(
    savedStateHandle: SavedStateHandle,
    private val repository: FairShareRepository,
    private val settings: AppSettings,
    private val insights: Insights,
) : ViewModel() {
    /** Weekly spending summaries (docs/ai.md), newest first. */
    val summaries: StateFlow<List<Insights.Summary>> = insights.all
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _summarizing = MutableStateFlow(false)
    val summarizing: StateFlow<Boolean> = _summarizing.asStateFlow()

    private val _summaryError = MutableStateFlow<String?>(null)
    val summaryError: StateFlow<String?> = _summaryError.asStateFlow()

    /** "Podsumuj teraz": the last 7 days, right away. */
    fun summarizeNow() {
        if (_summarizing.value) return
        _summarizing.value = true
        _summaryError.value = null
        viewModelScope.launch {
            try {
                insights.summarizeNow()
            } catch (e: Insights.NotPossible) {
                _summaryError.value = e.message
            } catch (e: AiClient.AiUnavailable) {
                // the reason of every model (limit, timeout, HTTP error): needed to tell what went wrong
                _summaryError.value = "Modele nie odpowiedziały: ${e.message}"
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _summaryError.value = "Nie udało się zrobić podsumowania."
            } finally {
                _summarizing.value = false
            }
        }
    }

    private val month = MutableStateFlow(YearMonth.now())
    private val groupId = MutableStateFlow(savedStateHandle.get<Long>("groupId")?.takeIf { it > 0 } ?: -1L)
    private val scope = MutableStateFlow(SpendScope.MY_SHARE)

    val monthOptions: List<YearMonth> = (0 until 18).map { YearMonth.now().minusMonths(it.toLong()) }

    val state: StateFlow<StatystykiUiState> = combine(
        month,
        groupId,
        scope,
        repository.groupSummaries,
        settings.monthlyBudgetGrosze,
    ) { selectedMonth, selectedGroup, selectedScope, groups, budget ->
        Filter(selectedMonth, selectedGroup, selectedScope, groups, budget)
    }.flatMapLatest { filter ->
        val from = filter.month.minusMonths(5).atDay(1).toEpochDay()
        val to = filter.month.atEndOfMonth().toEpochDay()
        val days = if (filter.scope == SpendScope.MY_SHARE) {
            repository.observeMyShareByDay(from, to, filter.groupId)
        } else {
            repository.observeAllSpendingByDay(from, to, filter.groupId)
        }
        val categories = if (filter.scope == SpendScope.MY_SHARE) {
            repository.observeMyCategoryTotals(filter.month, filter.groupId)
        } else {
            repository.observeAllCategoryTotals(filter.month, filter.groupId)
        }
        combine(days, categories) { dayTotals, categoryTotals ->
            val monthStart = filter.month.atDay(1).toEpochDay()
            val monthEnd = filter.month.atEndOfMonth().toEpochDay()
            val history = (5 downTo 0).map { offset ->
                val itemMonth = filter.month.minusMonths(offset.toLong())
                val start = itemMonth.atDay(1).toEpochDay()
                val end = itemMonth.atEndOfMonth().toEpochDay()
                val sum = dayTotals.filter { it.date in start..end }.sumOf { it.total }
                monthShortName(itemMonth.atDay(1)) to sum
            }
            StatystykiUiState(
                month = filter.month,
                monthTotal = dayTotals.filter { it.date in monthStart..monthEnd }.sumOf { it.total },
                categories = categoryTotals,
                monthlyHistory = history,
                groups = filter.groups,
                selectedGroupId = filter.groupId,
                scopeMine = filter.scope == SpendScope.MY_SHARE,
                budgetGrosze = filter.budget,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StatystykiUiState())

    fun selectMonth(value: YearMonth) {
        month.value = value
    }

    fun selectGroup(id: Long) {
        groupId.value = id
    }

    fun toggleScope() {
        scope.value = if (scope.value == SpendScope.MY_SHARE) SpendScope.ALL else SpendScope.MY_SHARE
    }

    fun setBudget(grosze: Long) = settings.setMonthlyBudget(grosze)

    private data class Filter(
        val month: YearMonth,
        val groupId: Long,
        val scope: SpendScope,
        val groups: List<GroupSummary>,
        val budget: Long,
    )
}

class AktywnoscViewModel(private val repository: FairShareRepository) : ViewModel() {
    val logs: StateFlow<List<ActivityItem>> = repository.activityItems
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val unread: StateFlow<Int> = repository.unreadActivityCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun markAllRead() {
        viewModelScope.launch { repository.markAllActivitySeen() }
    }

    fun markRead(id: Long) {
        viewModelScope.launch { repository.markActivitySeen(id) }
    }

    /** How many entries were deleted from the list; "Przywróć" brings them back. */
    val hidden: StateFlow<Int> = repository.hiddenActivityCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    /** Deletes entries from the list on this phone (the others in the group keep theirs). */
    fun delete(ids: List<Long>) {
        viewModelScope.launch { repository.hideActivity(ids) }
    }

    /** Brings deleted entries back: [ids] ("Cofnij"), or all of them when null ("Przywróć"). */
    fun restore(ids: List<Long>? = null) {
        viewModelScope.launch { repository.restoreActivity(ids) }
    }
}