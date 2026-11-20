package com.celue.ai.i18n

import com.celue.ai.ai.TurnContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LangTest {
    @Test fun uiFollowsSystemLocale() {
        assertEquals(Lang.ZH, Lang.ui(java.util.Locale.SIMPLIFIED_CHINESE))
        assertEquals(Lang.ZH, Lang.ui(java.util.Locale.TRADITIONAL_CHINESE))
        assertEquals(Lang.EN, Lang.ui(java.util.Locale.US))
        assertEquals(Lang.EN, Lang.ui(java.util.Locale.JAPAN))
    }

    @Test fun detectByScript() {
        assertEquals(Lang.ZH, Lang.detect("三分彩推演一期"))
        assertEquals(Lang.EN, Lang.detect("Predict the next sanfen draw"))
        assertEquals(Lang.EN, Lang.detect("predict 三分彩 next draw please"))
        assertEquals(Lang.ZH, Lang.detect("用 backtest 回测两套规则"))
        assertEquals(Lang.ZH, Lang.detect(""))
        assertEquals(Lang.ZH, Lang.detect(null))
        assertEquals(Lang.ZH, Lang.detect("2026315 07 19"))
        assertEquals("ja", Lang.scriptOf("次の特番号を予測して"))
        assertEquals("ko", Lang.scriptOf("다음 회차를 예측해줘"))
        // 还没有日文、韩文的表：退回英文
        assertEquals(Lang.EN, Lang.detect("次の特番号を予測して"))
    }

    @Test fun turnDefaultsToChinese() {
        assertEquals(Lang.ZH, TurnContext(1, "v", "m", emptyMap()).lang)
    }
}
