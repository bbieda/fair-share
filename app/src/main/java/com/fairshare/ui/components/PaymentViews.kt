package com.fairshare.ui.components

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.provider.ContactsContract
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.PersonAddAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.fairshare.data.model.PaymentMethods

/**
 * How someone wants to be paid back, one line per method they set (account number, phone for BLIK). A tap copies
 * the number as digits only, which is how banking apps take it. [compact]: small lines under a person in a list.
 */
@Composable
fun PaymentMethodsList(methods: PaymentMethods, modifier: Modifier = Modifier, compact: Boolean = false) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val copy: (String, String) -> Unit = { what, value ->
        clipboard.setText(AnnotatedString(value))
        // Android 13 and newer confirm copying by themselves
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Skopiowano $what", Toast.LENGTH_SHORT).show()
    }
    Column(modifier) {
        methods.account?.let { account ->
            PaymentLine("Konto", PaymentMethods.formatAccount(account), compact) { copy("numer konta", account) }
        }
        methods.phone?.let { phone ->
            PaymentLine("Telefon (BLIK)", PaymentMethods.formatPhone(phone), compact) { copy("numer telefonu", phone) }
        }
        methods.other?.let { other ->
            PaymentLine("Inne", other, compact) { copy("dane do spłaty", other) }
        }
    }
}

@Composable
private fun PaymentLine(label: String, value: String, compact: Boolean, onCopy: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Kopiuj", onClick = onCopy)
            .padding(vertical = if (compact) 2.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (compact) {
            Text(
                "$label: $value",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f, fill = false),
            )
        } else {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, style = MaterialTheme.typography.bodyLarge)
            }
        }
        Icon(
            Icons.Outlined.ContentCopy,
            contentDescription = "Kopiuj",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(if (compact) 14.dp else 20.dp),
        )
    }
}

/** Which part of the payment details a [PaymentFieldDialog] edits. [OTHER]: text typed before the two fields. */
enum class PaymentField { ACCOUNT, PHONE, OTHER }

/** Profil: the account number or the phone for BLIK, each on its own. An empty field removes it. */
@Composable
fun PaymentFieldDialog(
    field: PaymentField,
    current: PaymentMethods,
    onDismiss: () -> Unit,
    onConfirm: (PaymentMethods) -> Unit,
) {
    TextInputDialog(
        title = when (field) {
            PaymentField.ACCOUNT -> "Numer konta"
            PaymentField.PHONE -> "Telefon do BLIK"
            PaymentField.OTHER -> "Inne dane do spłat"
        },
        label = when (field) {
            PaymentField.ACCOUNT -> "26 cyfr, np. 61 1090 1014 ..."
            PaymentField.PHONE -> "9 cyfr, np. 500 600 700"
            PaymentField.OTHER -> "Np. Revolut, PayPal"
        },
        confirmLabel = "Zapisz",
        initialValue = when (field) {
            PaymentField.ACCOUNT -> current.account?.let(PaymentMethods::formatAccount)
            PaymentField.PHONE -> current.phone?.let(PaymentMethods::formatPhone)
            PaymentField.OTHER -> current.other
        }.orEmpty(),
        allowEmpty = true,
        validate = { text ->
            when (field) {
                PaymentField.ACCOUNT -> accountError(text)
                PaymentField.PHONE -> phoneError(text)
                PaymentField.OTHER -> null
            }
        },
        onDismiss = onDismiss,
        onConfirm = { text ->
            onConfirm(
                when (field) {
                    PaymentField.ACCOUNT -> current.copy(account = PaymentMethods.normalizeAccount(text))
                    PaymentField.PHONE -> current.copy(phone = PaymentMethods.normalizePhone(text))
                    PaymentField.OTHER -> current.copy(other = text.ifEmpty { null })
                },
            )
        },
    )
}

/** Rozlicz się: both numbers of someone without an account (they cannot set them themselves). */
@Composable
fun PaymentMethodsDialog(
    title: String,
    current: PaymentMethods,
    onDismiss: () -> Unit,
    onConfirm: (PaymentMethods) -> Unit,
) {
    var account by rememberSaveable { mutableStateOf(current.account?.let(PaymentMethods::formatAccount).orEmpty()) }
    var phone by rememberSaveable { mutableStateOf(current.phone?.let(PaymentMethods::formatPhone).orEmpty()) }
    var other by rememberSaveable { mutableStateOf(current.other.orEmpty()) }
    var showErrors by rememberSaveable { mutableStateOf(false) }
    val accountProblem = accountError(account.trim())
    val phoneProblem = phoneError(phone.trim())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = account,
                    onValueChange = { account = it },
                    label = { Text("Numer konta") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = showErrors && accountProblem != null,
                    supportingText = accountProblem?.takeIf { showErrors }?.let { message -> { Text(message) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("Telefon do BLIK") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    isError = showErrors && phoneProblem != null,
                    supportingText = phoneProblem?.takeIf { showErrors }?.let { message -> { Text(message) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                // only for text typed before there were two fields: it can be kept or cleared
                if (current.other != null) {
                    OutlinedTextField(
                        value = other,
                        onValueChange = { other = it },
                        label = { Text("Inne") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (accountProblem != null || phoneProblem != null) {
                    showErrors = true
                } else {
                    onConfirm(
                        PaymentMethods(
                            account = PaymentMethods.normalizeAccount(account),
                            phone = PaymentMethods.normalizePhone(phone),
                            other = other.trim().ifEmpty { null },
                        ),
                    )
                    onDismiss()
                }
            }) { Text("Zapisz") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Anuluj") } },
    )
}

private fun accountError(text: String): String? =
    if (text.isEmpty() || PaymentMethods.normalizeAccount(text) != null) null else "Numer konta ma 26 cyfr (może zaczynać się od PL)"

private fun phoneError(text: String): String? =
    if (text.isEmpty() || PaymentMethods.normalizePhone(text) != null) null else "Numer telefonu ma 9 cyfr (może być z +48)"

/**
 * Everything at once, besides copying each number: "Do kontaktów" opens the phone's new-contact screen filled in
 * (name, phone for BLIK, account number in the notes), "Udostępnij" sends the details as text (Messenger, SMS,
 * or "Kopiuj" in the share sheet). No permission needed: the system apps do the rest.
 */
@Composable
fun PaymentActions(name: String, methods: PaymentMethods, modifier: Modifier = Modifier, toContacts: Boolean = true) {
    val context = LocalContext.current
    val start: (Intent) -> Unit = { intent ->
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "Brak aplikacji, która to obsłuży", Toast.LENGTH_SHORT).show()
        }
    }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (toContacts && (methods.phone != null || methods.account != null)) {
            SmallAction(Icons.Outlined.PersonAddAlt, "Do kontaktów") {
                start(
                    Intent(ContactsContract.Intents.Insert.ACTION).apply {
                        type = ContactsContract.RawContacts.CONTENT_TYPE
                        putExtra(ContactsContract.Intents.Insert.NAME, name)
                        methods.phone?.let { phone ->
                            putExtra(ContactsContract.Intents.Insert.PHONE, "+48 ${PaymentMethods.formatPhone(phone)}")
                            putExtra(ContactsContract.Intents.Insert.PHONE_TYPE, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
                        }
                        val notes = listOfNotNull(
                            methods.account?.let { "Konto: ${PaymentMethods.formatAccount(it)}" },
                            methods.other,
                        )
                        if (notes.isNotEmpty()) putExtra(ContactsContract.Intents.Insert.NOTES, notes.joinToString("\n"))
                    },
                )
            }
        }
        SmallAction(Icons.Outlined.Share, "Udostępnij") {
            val text = "$name\n${methods.encode().orEmpty()}"
            start(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    },
                    "Dane do spłaty: $name",
                ),
            )
        }
    }
}

@Composable
private fun SmallAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    }
}
