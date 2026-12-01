package com.fairshare.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DebtSimplifierTest {
    private val ania = NetBalance(1, "a", 0)
    private val bartek = NetBalance(2, "b", 0)
    private val celina = NetBalance(3, "c", 0)
    private val darek = NetBalance(4, "d", 0)

    @Test
    fun `a chain of debts becomes one transfer`() {
        // Ania owes Bartek 50, Bartek owes Celina 50: Bartek is even, Ania pays Celina
        val plan = DebtSimplifier.transfers(listOf(ania.copy(balance = -5000), bartek, celina.copy(balance = 5000)))
        assertEquals(listOf(Transfer(1, 3, 5000)), plan)
    }

    @Test
    fun `two people settle with one transfer`() {
        val plan = DebtSimplifier.transfers(listOf(ania.copy(balance = 1234), bartek.copy(balance = -1234)))
        assertEquals(listOf(Transfer(2, 1, 1234)), plan)
    }

    @Test
    fun `everyone ends even with at most people minus one transfers`() {
        val balances = listOf(
            ania.copy(balance = 9000),
            bartek.copy(balance = -2500),
            celina.copy(balance = -4000),
            darek.copy(balance = -2500),
        )
        val plan = DebtSimplifier.transfers(balances)
        assertTrue(plan.size <= balances.size - 1)
        val after = balances.associate { it.userId to it.balance }.toMutableMap()
        plan.forEach { t ->
            assertTrue(t.amount > 0)
            after[t.fromUserId] = after.getValue(t.fromUserId) + t.amount
            after[t.toUserId] = after.getValue(t.toUserId) - t.amount
        }
        assertTrue(after.values.all { it == 0L })
    }

    @Test
    fun `ties are broken by the shared key, not by the order of the list`() {
        val balances = listOf(ania.copy(balance = 1000), bartek.copy(balance = 1000), celina.copy(balance = -1000), darek.copy(balance = -1000))
        val plan = DebtSimplifier.transfers(balances)
        assertEquals(plan, DebtSimplifier.transfers(balances.reversed()))
        assertEquals(Transfer(3, 1, 1000), plan.first())
    }

    @Test
    fun `nothing to do when everyone is even`() {
        assertEquals(emptyList<Transfer>(), DebtSimplifier.transfers(listOf(ania, bartek)))
    }
}
