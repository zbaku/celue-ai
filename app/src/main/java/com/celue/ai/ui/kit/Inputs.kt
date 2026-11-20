package com.celue.ai.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.celue.ai.ui.theme.tk

/** 表单字段名（样稿 .fl）。 */
@Composable
fun FieldLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(start = 2.dp, end = 2.dp, top = 18.dp, bottom = 8.dp), style = TextStyle(fontSize = 13.5.sp, color = tk.dim))
}

/** 输入框（样稿 .inp）：淡底细边，聚焦时金边。 */
@Composable
fun InputBox(
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    minHeight: Dp = 0.dp,
    leading: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val t = tk
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    val style = TextStyle(fontSize = 16.sp, lineHeight = if (singleLine) 22.sp else 26.sp, color = t.text)
    BasicTextField(
        value, onValue,
        modifier.fillMaxWidth(),
        singleLine = singleLine,
        textStyle = style,
        cursorBrush = SolidColor(t.gold),
        interactionSource = src,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboardType),
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth().heightIn(min = minHeight).clip(RoundedCornerShape(14.dp)).background(t.raise)
                    .border(1.dp, if (focused) t.gold else t.line, RoundedCornerShape(14.dp))
                    .padding(start = if (leading != null) 14.dp else 15.dp, end = if (trailing != null) 6.dp else 15.dp, top = 14.dp, bottom = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (leading != null) { LineIcon(leading, t.dim, 20.dp); Spacer(Modifier.width(12.dp)) }
                    Box(Modifier.weight(1f)) {
                        if (value.isEmpty()) Text(placeholder, style = style.copy(color = t.faint), maxLines = if (singleLine) 1 else Int.MAX_VALUE)
                        inner()
                    }
                    if (trailing != null) { Spacer(Modifier.width(6.dp)); trailing() }
                }
            }
        },
    )
}
