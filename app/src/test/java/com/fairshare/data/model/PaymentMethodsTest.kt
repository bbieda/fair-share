package com.fairshare.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaymentMethodsTest {
    private val both = PaymentMethods(account = "61109010140000071219812874", phone = "500600700")

    @Test
    fun `stored as readable lines and read back`() {
        assertEquals("Konto: 61 1090 1014 0000 0712 1981 2874\nTelefon: 500 600 700", both.encode())
        assertEquals(both, PaymentMethods.parse(both.encode()))
        assertTrue(PaymentMethods.parse("  ").isEmpty)
        assertNull(PaymentMethods().encode())
    }

    @Test
    fun `text typed before the two fields`() {
        assertEquals(PaymentMethods(phone = "500600700"), PaymentMethods.parse("BLIK: 500 600 700"))
        assertEquals(PaymentMethods(phone = "500600700"), PaymentMethods.parse("tel +48 500-600-700"))
        assertEquals(PaymentMethods(account = "61109010140000071219812874"), PaymentMethods.parse("PL61 1090 1014 0000 0712 1981 2874"))
        assertEquals(both, PaymentMethods.parse("konto 61109010140000071219812874 albo blik 500600700"))
        assertEquals(PaymentMethods(phone = "500600700", other = "Revolut @ania"), PaymentMethods.parse("BLIK 500600700\nRevolut @ania"))
        assertNull(PaymentMethods.parse("61109010140000071219812874").phone)
    }

    @Test
    fun `numbers as typed`() {
        assertEquals("61109010140000071219812874", PaymentMethods.normalizeAccount("pl 61 1090-1014 0000 0712 1981 2874"))
        assertNull(PaymentMethods.normalizeAccount("1234"))
        assertEquals("500600700", PaymentMethods.normalizePhone("+48 500 600 700"))
        assertEquals("500600700", PaymentMethods.normalizePhone("48500600700"))
        assertNull(PaymentMethods.normalizePhone("12345"))
    }
}
