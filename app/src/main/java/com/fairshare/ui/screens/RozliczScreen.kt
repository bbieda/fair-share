package com.fairshare.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.fairshare.data.PendingSettlement
import com.fairshare.data.db.SettlementLine
import com.fairshare.data.model.PaymentMethods
import com.fairshare.data.model.Money
import com.fairshare.ui.components.PersonAvatar
import com.fairshare.ui.components.BackHeader
import com.fairshare.ui.components.EmptyHint
import com.fairshare.ui.components.PaymentActions
import com.fairshare.ui.components.PaymentMethodsDialog
import com.fairshare.ui.components.PaymentMethodsList
import com.fairshare.ui.components.LetterAvatar
import com.fairshare.ui.components.SectionCard
import com.fairshare.ui.components.avatarColorsFor
import com.fairshare.ui.components.initialOf
import com.fairshare.ui.theme.Negative
import com.fairshare.ui.theme.Positive
import com.fairshare.ui.viewmodel.AppViewModelProvider
import com.fairshare.ui.viewmodel.RozliczViewModel
import kotlin.math.abs

@Composable
fun RozliczScreen(
    onBack: () -> Unit = {},
    viewModel: RozliczViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val lines: List<SettlementLine> by viewModel.lines.collectAsStateWithLifecycle()
    val pending: List<PendingSettlement> by viewModel.pending.collectAsStateWithLifecycle()
    val me by viewModel.me.collectAsStateWithLifecycle()

    // balance < 0: I owe that person, balance > 0: that person owes me
    val toPay = lines.filter { it.balance < 0 }
    val toReceive = lines.filter { it.balance > 0 }
    val totalToPay = toPay.sumOf { abs(it.balance) }
    val totalToReceive = toReceive.sumOf { it.balance }

    // The line that is being settled in the dialog (remembered by person + group, not by object)
    var settling by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var editingPaymentFor by remember { mutableStateOf<Long?>(null) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
    ) {
        BackHeader("Rozlicz się", onBack)

        SectionCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        ) {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SummaryAmount("Oddajesz", Money.format(totalToPay), Negative, Modifier.weight(1f))
                SummaryAmount("Dostaniesz", Money.format(totalToReceive), Positive, Modifier.weight(1f))
            }
        }

        error?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        if (pending.isNotEmpty()) {
            PendingSettlementsCard(
                items = pending,
                onConfirm = viewModel::confirm,
                onReject = viewModel::reject,
                onCancel = viewModel::cancel,
                modifier = Modifier.padding(top = 12.dp),
            )
        }

        SectionTitle("Ty oddajesz", Modifier.padding(top = 16.dp))
        if (toPay.isEmpty()) {
            EmptyHint("Nie masz nic do oddania.")
        } else {
            toPay.forEach { line ->
                SettlementRow(
                    line = line,
                    amountColor = Negative,
                    // when I have to pay, show where the money should go: the account and/or phone the person set,
                    // each copied with a tap
                    payment = PaymentMethods.parse(line.paymentDetails),
                    paymentHint = when {
                        !PaymentMethods.parse(line.paymentDetails).isEmpty -> if (line.hasAccount) null else "Zmień dane do spłaty"
                        line.hasAccount -> "${line.name} nie podał(a) jeszcze danych do spłaty"
                        else -> "Dodaj dane do spłaty tej osoby"
                    },
                    // someone with an account sets them in their own profile; for the others I can type them in
                    onPaymentClick = { if (!line.hasAccount) editingPaymentFor = line.userId },
                ) {
                    if (line.left > 0) {
                        FilledTonalButton(
                            onClick = { settling = line.userId to line.groupId },
                            modifier = Modifier.height(40.dp),
                        ) { Text("Zapisz spłatę") }
                    }
                }
            }
        }

        SectionTitle("Oddają tobie", Modifier.padding(top = 8.dp))
        if (toReceive.isEmpty()) {
            EmptyHint("Nikt nie jest ci winien.")
        } else {
            toReceive.forEach { line ->
                SettlementRow(
                    line = line,
                    amountColor = Positive,
                    paymentHint = null,
                    onPaymentClick = {},
                ) {
                    if (line.left > 0) {
                        OutlinedButton(
                            onClick = { settling = line.userId to line.groupId },
                            modifier = Modifier.height(40.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary),
                        ) { Text("Rozlicz") }
                    }
                }
            }
        }

        // Payment details of the phone owner: the other side needs them to pay me back
        PaymentMethods.parse(me?.paymentDetails).takeIf { !it.isEmpty }?.let { mine ->
            SectionTitle("Twoje dane do spłat", Modifier.padding(top = 8.dp))
            PaymentMethodsList(mine)
            PaymentActions(me?.name.orEmpty(), mine, toContacts = false)
            Text(
                "Dotknij numeru, żeby go skopiować, albo wyślij wszystko przez Udostępnij. Zmienisz je w Profilu.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Row(
            modifier = Modifier
                .padding(top = 16.dp)
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                Icons.Outlined.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Text(
                "Salda są liczone osobno dla każdej grupy. W grupie z trzema lub więcej osobami długi są " +
                    "uproszczone, więc możesz oddawać komuś, z kim nie dzieliłeś wydatku, za to przelewów jest " +
                    "jak najmniej. Możesz rozliczyć całą kwotę albo tylko jej część. Spłatę z osobą, która ma " +
                    "konto, musi potwierdzić druga strona; do tego czasu salda się nie zmieniają.",
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    // ---- Settle dialog ----
    val line = settling?.let { (userId, groupId) -> lines.firstOrNull { it.userId == userId && it.groupId == groupId } }
    if (settling != null && line == null) settling = null // the line is gone (already settled)
    if (line != null) {
        SettleDialog(
            line = line,
            onDismiss = { settling = null },
            onConfirm = { amount ->
                error = null
                viewModel.settle(line, amount, onError = { error = it })
                settling = null
            },
        )
    }

    // ---- Payment details of another person ----
    editingPaymentFor?.let { userId ->
        val person = lines.firstOrNull { it.userId == userId }
        if (person != null) {
            PaymentMethodsDialog(
                title = "Dane do spłaty: ${person.name}",
                current = PaymentMethods.parse(person.paymentDetails),
                onDismiss = { editingPaymentFor = null },
                onConfirm = { methods -> viewModel.savePaymentDetails(userId, methods.encode().orEmpty()) },
            )
        } else {
            editingPaymentFor = null
        }
    }
}

/** Asks for the amount (the full debt is prefilled) so a part of the debt can be settled too. */
@Composable
private fun SettleDialog(
    line: SettlementLine,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit,
) {
    // what already waits for confirmation cannot be recorded again
    val full = line.left
    var input by rememberSaveable(line.userId, line.groupId) { mutableStateOf(Money.formatInput(full)) }
    val amount = Money.parse(input)
    val valid = amount != null && amount <= full
    val iOwe = line.balance < 0

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (iOwe) "Spłata dla ${line.name}" else "Spłata od ${line.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Grupa: ${line.groupName}. Saldo: ${Money.formatPln(abs(line.balance))}" +
                        (if (Money.converted) " (${Money.format(abs(line.balance))})." else ".") +
                        if (line.pending > 0) " Czeka na potwierdzenie: ${Money.formatPln(line.pending)}." else "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (line.hasAccount) {
                    Text(
                        "${line.name} dostanie spłatę do potwierdzenia. Saldo zmieni się, gdy ją potwierdzi.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = { new -> input = new.filter { it.isDigit() || it == ',' || it == '.' } },
                    label = { Text("Kwota") },
                    suffix = { Text("zł") },
                    singleLine = true,
                    isError = input.isNotEmpty() && !valid,
                    supportingText = {
                        if (input.isNotEmpty() && !valid) Text("Wpisz kwotę od 0,01 do ${Money.formatPln(full)}")
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { amount?.let(onConfirm) }, enabled = valid) { Text("Zapisz") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Anuluj") } },
    )
}

@Composable
private fun SummaryAmount(label: String, amount: String, color: Color, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(amount, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, color = color)
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .height(36.dp)
            .padding(top = 8.dp),
    )
}

@Composable
private fun SettlementRow(
    line: SettlementLine,
    amountColor: Color,
    paymentHint: String?,
    onPaymentClick: () -> Unit,
    /** Where to send the money (only when I pay): each method the person set, copied with a tap. */
    payment: PaymentMethods? = null,
    action: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PersonAvatar(line.name, line.userId)
        Column(Modifier.weight(1f)) {
            Text(line.name, style = MaterialTheme.typography.bodyLarge)
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = amountColor)) {
                        append(Money.format(abs(line.balance)))
                    }
                    append(" · ")
                    append(line.groupName)
                },
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (line.pending > 0) {
                Text(
                    "Czeka na potwierdzenie: ${Money.format(line.pending)}",
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            payment?.takeIf { !it.isEmpty }?.let { methods ->
                PaymentMethodsList(methods, Modifier.padding(top = 2.dp), compact = true)
                PaymentActions(line.name, methods)
            }
            if (paymentHint != null) {
                Text(
                    paymentHint,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable(onClick = onPaymentClick),
                )
            }
        }
        action()
    }
}

/**
 * Repayments waiting for confirmation (docs/chmura.md): the ones the other side recorded and I answer
 * (Potwierdź / Odrzuć), and, with [onCancel], the ones I recorded and wait for. None of them changes a balance
 * until it is confirmed; a rejected one disappears, as if it had not been recorded.
 */
@Composable
internal fun PendingSettlementsCard(
    items: List<PendingSettlement>,
    onConfirm: (PendingSettlement) -> Unit,
    onReject: (PendingSettlement) -> Unit,
    modifier: Modifier = Modifier,
    onCancel: ((PendingSettlement) -> Unit)? = null,
) {
    var rejecting by remember { mutableStateOf<PendingSettlement?>(null) }
    SectionCard(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Spłaty do potwierdzenia", style = MaterialTheme.typography.titleSmall)
            items.forEach { item ->
                val amount = Money.format(item.row.amount)
                val text = when {
                    item.awaitsMe && item.iPaid -> "${item.otherName} zapisał(a), że oddałeś(-aś) $amount"
                    item.awaitsMe -> "${item.otherName} zapisał(a), że oddał(a) Ci $amount"
                    item.iPaid -> "Czeka, aż ${item.otherName} potwierdzi, że dostał(a) $amount"
                    else -> "Czeka, aż ${item.otherName} potwierdzi, że oddał(a) Ci $amount"
                }
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PersonAvatar(item.otherName, if (item.iPaid) item.row.receiverId else item.row.payerId, size = 36.dp)
                        Column(Modifier.weight(1f)) {
                            Text(text, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                item.row.groupName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (item.awaitsMe) {
                            TextButton(onClick = { rejecting = item }) {
                                Text("Odrzuć", color = MaterialTheme.colorScheme.error)
                            }
                            FilledTonalButton(onClick = { onConfirm(item) }, modifier = Modifier.height(40.dp)) {
                                Text("Potwierdź")
                            }
                        } else if (onCancel != null) {
                            TextButton(onClick = { onCancel(item) }) { Text("Anuluj spłatę") }
                        }
                    }
                }
            }
        }
    }

    rejecting?.let { item ->
        AlertDialog(
            onDismissRequest = { rejecting = null },
            title = { Text("Odrzucić spłatę?") },
            text = {
                Text(
                    "${Money.format(item.row.amount)} od ${item.otherName} (${item.row.groupName}) zniknie, " +
                        "a saldo zostanie takie jak przed jej zapisaniem. ${item.otherName} zobaczy to w aktywności."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onReject(item)
                    rejecting = null
                }) { Text("Odrzuć", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { rejecting = null }) { Text("Anuluj") } },
        )
    }
}
