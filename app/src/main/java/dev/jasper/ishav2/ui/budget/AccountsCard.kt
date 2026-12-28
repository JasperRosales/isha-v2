package dev.jasper.ishav2.ui.budget

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.jasper.ishav2.data.AccountBalance
import dev.jasper.ishav2.data.AccountsView
import dev.jasper.ishav2.data.BankAccount
import dev.jasper.ishav2.data.formatMoney
import dev.jasper.ishav2.ui.components.NeuSurface
import dev.jasper.ishav2.ui.components.SyncButton
import dev.jasper.ishav2.ui.theme.IshaAccent
import dev.jasper.ishav2.ui.theme.IshaDanger
import dev.jasper.ishav2.ui.theme.IshaInk
import dev.jasper.ishav2.ui.theme.IshaMuted
import dev.jasper.ishav2.ui.theme.IshaSurfaceHi
import dev.jasper.ishav2.util.relativeTime

/** What the account dialog is open for: a new account, a suggested one, or one already saved. */
data class AccountEdit(val account: BankAccount? = null, val balance: Double? = null, val suggested: Boolean = false)

/** Bank balances: the amount the user entered, kept current by bank emails. */
@Composable
fun AccountsCard(
    view: AccountsView,
    currency: String,
    syncedAt: Long,
    syncing: Boolean,
    onSync: () -> Unit,
    onEdit: (AccountEdit) -> Unit
) {
    NeuSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        Column {
            Row(Modifier.padding(start = 18.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Accounts · estimated", color = IshaMuted, style = MaterialTheme.typography.labelMedium)
                    view.total?.let {
                        Text(signedMoney(currency, it), color = IshaInk, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        text = if (syncedAt > 0) "Bank emails checked ${relativeTime(syncedAt)}" else "Bank emails not checked yet",
                        color = IshaMuted,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                SyncButton(busy = syncing, onClick = onSync)
            }
            view.accounts.forEach { item ->
                AccountRow(
                    title = "${item.account.bank} ···· ${item.account.last4}",
                    detail = detailOf(item),
                    value = item.balance?.let { signedMoney(currency, it) } ?: "Set balance",
                    onClick = { onEdit(AccountEdit(item.account, item.balance)) }
                )
            }
            view.suggestions.forEach { account ->
                AccountRow(
                    title = "${account.bank} ···· ${account.last4}",
                    detail = "Sent you money. Is this yours too?",
                    value = "Review",
                    onClick = { onEdit(AccountEdit(account, suggested = true)) }
                )
            }
            TextButton(onClick = { onEdit(AccountEdit()) }, modifier = Modifier.padding(start = 6.dp)) {
                Text("+ Add account", color = IshaAccent)
            }
        }
    }
}

private fun detailOf(item: AccountBalance): String = when {
    item.balance == null -> "Enter what your bank app shows to start tracking"
    item.unreadMails > 0 -> "May be off: ${item.unreadMails} bank email(s) couldn't be read. Tap to correct"
    item.lastMovementAt != null -> "Last movement ${relativeTime(item.lastMovementAt)}"
    else -> "No emails seen for this account. Update it by hand"
}

@Composable
private fun AccountRow(title: String, detail: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = IshaInk, style = MaterialTheme.typography.labelLarge)
            Text(detail, color = IshaMuted, style = MaterialTheme.typography.labelSmall)
        }
        Text(value, color = IshaInk, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
fun AccountDialog(
    edit: AccountEdit,
    currency: String,
    onDismiss: () -> Unit,
    onSave: (bank: String, last4: String, amount: Double) -> Unit,
    onHide: (BankAccount) -> Unit
) {
    val account = edit.account
    var bank by remember { mutableStateOf(account?.bank.orEmpty()) }
    var last4 by remember { mutableStateOf(account?.last4.orEmpty()) }
    var amount by remember { mutableStateOf(edit.balance?.takeIf { it >= 0 }?.let { formatMoney("", it) }.orEmpty()) }
    val value = amount.replace(",", "").toDoubleOrNull()
    val valid = value != null && bank.isNotBlank() && last4.length == 4

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = IshaSurfaceHi,
        title = { Text(account?.let { "${it.bank} ···· ${it.last4}" } ?: "Add account", color = IshaInk) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Enter the balance your bank app shows right now. Bank emails don't include it, " +
                        "so isha starts here and applies each new one.",
                    color = IshaMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                if (account == null) {
                    Field(value = bank, onValueChange = { bank = it.take(30) }, placeholder = "Bank, e.g. GoTyme")
                    Field(
                        value = last4,
                        onValueChange = { last4 = it.filter(Char::isDigit).take(4) },
                        placeholder = "Last 4 digits only",
                        keyboard = KeyboardType.Number
                    )
                }
                Field(
                    value = amount,
                    onValueChange = { amount = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' } },
                    placeholder = "${currency}0",
                    keyboard = KeyboardType.Decimal,
                    large = true
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { value?.let { onSave(bank, last4, it) } }, enabled = valid) {
                Text("Save", color = if (valid) IshaAccent else IshaMuted)
            }
        },
        dismissButton = {
            Row {
                if (account != null) {
                    TextButton(onClick = { onHide(account) }) {
                        Text(if (edit.suggested) "Not mine" else "Remove", color = IshaDanger)
                    }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

private fun signedMoney(currency: String, amount: Double): String =
    (if (amount < 0) "−" else "") + formatMoney(currency, kotlin.math.abs(amount))
