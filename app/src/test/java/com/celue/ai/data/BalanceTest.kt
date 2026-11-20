package com.celue.ai.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BalanceTest {
    @Test fun urlOnlyForVendorsThatHaveOne() {
        assertEquals("https://api.deepseek.com/user/balance", balanceUrl("deepseek", "https://api.deepseek.com/anthropic"))
        assertEquals("http://127.0.0.1:8787/user/balance", balanceUrl("deepseek", "http://127.0.0.1:8787/anthropic"))
        assertEquals("https://api.moonshot.cn/v1/users/me/balance", balanceUrl("kimi", "https://api.moonshot.cn/anthropic"))
        assertNull(balanceUrl("anthropic", "https://api.anthropic.com"))
        assertNull(balanceUrl("deepseek", "not a url"))
    }

    @Test fun deepseekBody() {
        val body = """{"is_available":true,"balance_infos":[{"currency":"CNY","total_balance":"110.00","granted_balance":"10.00","topped_up_balance":"100.00"}]}"""
        assertEquals(Balance("CNY", "110.00"), parseBalance("deepseek", body))
    }

    @Test fun moonshotBody() {
        val body = """{"code":0,"data":{"available_balance":49.58,"voucher_balance":46.58,"cash_balance":3.0},"scode":"0x0","status":true}"""
        assertEquals(Balance("CNY", "49.58"), parseBalance("kimi", body))
    }

    @Test fun badBodiesGiveNothing() {
        assertNull(parseBalance("deepseek", "{}"))
        assertNull(parseBalance("deepseek", "oops"))
        assertNull(parseBalance("kimi", """{"code":1,"error":"x"}"""))
    }

    @Test fun shownWithCurrencySign() {
        assertEquals("¥110.00", Balance("CNY", "110.00").text)
        assertEquals("$5.20", Balance("USD", "5.20").text)
        assertEquals("12.00 EUR", Balance("EUR", "12.00").text)
    }
}
