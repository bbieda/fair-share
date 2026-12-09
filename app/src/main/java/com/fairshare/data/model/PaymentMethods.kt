package com.fairshare.data.model

/**
 * How someone wants to be paid back: a bank account number and/or a phone number for a BLIK transfer.
 *
 * Kept as readable text in the one payment-details field (users.paymentDetails on the phone, fs_persons.
 * payment_details on the server), one line per method:
 *
 *     Konto: 61 1090 1014 0000 0712 1981 2874
 *     Telefon: 500 600 700
 *
 * so neither database changes and an older version of the app still shows something sensible. Text typed before
 * there were two fields is read too: a 26-digit number is the account, a 9-digit one the phone, and anything else
 * stays as [other].
 */
data class PaymentMethods(
    /** 26 digits (Polish account number), null = not given. */
    val account: String? = null,
    /** 9 digits, null = not given. */
    val phone: String? = null,
    /** Older free text that is neither, shown as it was typed. */
    val other: String? = null,
) {
    val isEmpty: Boolean get() = account == null && phone == null && other == null

    /** The text to store; null when nothing is left. */
    fun encode(): String? = listOfNotNull(
        account?.let { "$ACCOUNT_LABEL: ${formatAccount(it)}" },
        phone?.let { "$PHONE_LABEL: ${formatPhone(it)}" },
        other,
    ).joinToString("\n").ifEmpty { null }

    companion object {
        private const val ACCOUNT_LABEL = "Konto"
        private const val PHONE_LABEL = "Telefon"

        /** 26 digits in a row, maybe split by spaces or dashes, not part of a longer number. */
        private val ACCOUNT = Regex("""(?<![\d])(?:PL\s?)?\d(?:[ -]?\d){25}(?![ -]?\d)""", RegexOption.IGNORE_CASE)

        /** 9 digits (3-3-3 or in one go), maybe with +48 in front, not part of a longer number. */
        private val PHONE = Regex("""(?<![\d+])(?:\+?48[ -]?)?\d{3}[ -]?\d{3}[ -]?\d{3}(?![ -]?\d)""")

        /** Words around numbers in older free text ("BLIK: ...", "nr konta ..."): not worth keeping on their own. */
        private val FILLER = Regex("""(?i)\b(blik|konto|konta|nr|numer|tel|telefon|telefonu|iban|lub|albo|or)\b|[^\p{L}\d]""")

        fun parse(text: String?): PaymentMethods {
            if (text.isNullOrBlank()) return PaymentMethods()
            var account: String? = null
            var phone: String? = null
            val other = mutableListOf<String>()
            for (raw in text.lines()) {
                var line = raw.trim()
                if (line.isEmpty()) continue
                ACCOUNT.find(line)?.takeIf { account == null }?.let { match ->
                    account = normalizeAccount(match.value)
                    line = line.removeRange(match.range)
                }
                PHONE.find(line)?.takeIf { phone == null }?.let { match ->
                    phone = normalizePhone(match.value)
                    line = line.removeRange(match.range)
                }
                // what is left besides labels and punctuation, e.g. "Revolut @ania"
                val rest = line.trim().trim(':', '-', ',', ';', '/').trim()
                if (FILLER.replace(rest, "").isNotEmpty()) other += rest
            }
            return PaymentMethods(account, phone, other.joinToString("\n").ifEmpty { null })
        }

        /** 26 digits from what was typed ("PL", spaces and dashes allowed); null when it is not an account number. */
        fun normalizeAccount(input: String): String? {
            val compact = input.uppercase().replace(Regex("""[\s-]"""), "").removePrefix("PL")
            return compact.takeIf { it.length == 26 && it.all(Char::isDigit) }
        }

        /** 9 digits from what was typed (+48 in front, spaces and dashes allowed); null when it is not a phone number. */
        fun normalizePhone(input: String): String? {
            val digits = input.replace(Regex("""[\s()-]"""), "")
                .removePrefix("+48").let { if (it.length == 11 && it.startsWith("48")) it.drop(2) else it }
            return digits.takeIf { it.length == 9 && it.all(Char::isDigit) }
        }

        /** "61 1090 1014 0000 0712 1981 2874" */
        fun formatAccount(digits: String): String = digits.take(2) + " " + digits.drop(2).chunked(4).joinToString(" ")

        /** "500 600 700" */
        fun formatPhone(digits: String): String = digits.chunked(3).joinToString(" ")
    }
}
