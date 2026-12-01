package com.fairshare.data.model

/** One person's net balance in a group, in grosze: > 0 the others owe them. [key] (the shared uid) breaks ties. */
data class NetBalance(val userId: Long, val key: String, val balance: Long)

/** [fromUserId] pays [toUserId] [amount] grosze. */
data class Transfer(val fromUserId: Long, val toUserId: Long, val amount: Long)

/**
 * Turns the balances of one group into as few repayments as practical: whoever owes the most pays whoever is owed
 * the most, until everyone is even. With three or more people that is often fewer transfers than paying back each
 * expense separately (Ania owes Bartek and Bartek owes Celina the same: Ania pays Celina directly), and never more
 * than one less than the number of people.
 *
 * Every phone of the group must get the same plan, so ties are broken by [NetBalance.key] (the uid shared with the
 * server), never by local ids.
 */
object DebtSimplifier {
    fun transfers(balances: List<NetBalance>): List<Transfer> {
        val creditors = balances.filter { it.balance > 0 }.map { Slot(it.userId, it.key, it.balance) }.toMutableList()
        val debtors = balances.filter { it.balance < 0 }.map { Slot(it.userId, it.key, -it.balance) }.toMutableList()
        val result = mutableListOf<Transfer>()
        while (creditors.isNotEmpty() && debtors.isNotEmpty()) {
            val creditor = creditors.largest()
            val debtor = debtors.largest()
            val amount = minOf(creditor.left, debtor.left)
            result += Transfer(fromUserId = debtor.userId, toUserId = creditor.userId, amount = amount)
            creditor.left -= amount
            debtor.left -= amount
            if (creditor.left == 0L) creditors.remove(creditor)
            if (debtor.left == 0L) debtors.remove(debtor)
        }
        return result
    }

    private class Slot(val userId: Long, val key: String, var left: Long)

    /** The largest amount left; between equal amounts the smallest key, so the order is the same everywhere. */
    private fun List<Slot>.largest(): Slot =
        maxWith(compareBy<Slot> { it.left }.thenByDescending { it.key })
}
