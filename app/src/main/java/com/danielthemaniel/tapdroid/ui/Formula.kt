package com.danielthemaniel.tapdroid.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.danielthemaniel.tapdroid.expr.EmptyResolver
import com.danielthemaniel.tapdroid.expr.Expr
import com.danielthemaniel.tapdroid.expr.ExprException
import com.danielthemaniel.tapdroid.expr.Funcs
import com.danielthemaniel.tapdroid.expr.Resolver
import com.danielthemaniel.tapdroid.expr.VarRef

/** What the formula window can offer: variable names and a resolver for live previews. */
data class FormulaContext(
    val locals: List<String> = emptyList(),
    val globals: List<String> = emptyList(),
    val resolver: Resolver = EmptyResolver,
)

val LocalFormula = compositionLocalOf { FormulaContext() }

@Composable
private fun FxButton(onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 6.dp), modifier = Modifier.padding(end = 2.dp)) {
        Text("f(x)", fontStyle = FontStyle.Italic, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Serif)
    }
}

/** Numeric field that also accepts an expression, e.g. "$dict[3] + 2 * $$globalVar". */
@Composable
fun DynField(label: String, value: String, modifier: Modifier = Modifier.fillMaxWidth(), onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val plain = Expr.isPlainNumber(value)
    val err = remember(value) { if (plain) null else Expr.syntaxError(value) }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        isError = err != null,
        supportingText = if (err != null) ({ Text(err) }) else if (!plain) ({ Text("Formula") }) else null,
        keyboardOptions = KeyboardOptions(keyboardType = if (plain) KeyboardType.Number else KeyboardType.Text),
        trailingIcon = { FxButton { open = true } },
        textStyle = if (plain) LocalTextStyle.current else LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 14.sp),
        modifier = modifier,
    )
    if (open) FormulaDialog(label, value, textMode = false, onDismiss = { open = false }) { onChange(it); open = false }
}

/** Text field where {expressions} are filled in at run time. */
@Composable
fun DynTextField(label: String, value: String, modifier: Modifier = Modifier.fillMaxWidth(), singleLine: Boolean = true, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val err = remember(value) { if (Expr.hasDynamic(value) || value.contains('}')) Expr.templateError(value) else null }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = singleLine,
        isError = err != null,
        supportingText = if (err != null) ({ Text(err) }) else null,
        trailingIcon = { FxButton { open = true } },
        modifier = modifier,
    )
    if (open) FormulaDialog(label, "", textMode = true, onDismiss = { open = false }) { expr ->
        onChange(value + "{" + expr + "}"); open = false
    }
}

/** A variable name: $local or $$global (a bare name means local). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VarRefField(label: String, value: String, optional: Boolean = false, onChange: (String) -> Unit) {
    val ctx = LocalFormula.current
    val bad = value.isNotBlank() && VarRef.parse(value) == null
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter { c -> c.isLetterOrDigit() || c == '_' || c == '$' }) },
        label = { Text(label) },
        singleLine = true,
        isError = bad || (!optional && value.isBlank()),
        supportingText = { Text(if (bad) "Use \$name (this macro) or \$\$name (global)" else "\$name = local, \$\$name = global") },
        modifier = Modifier.fillMaxWidth(),
    )
    val chips = ctx.locals.map { "\$$it" } + ctx.globals.map { "\$\$$it" }
    val cur = VarRef.parse(value)?.toString()
    val others = chips.filter { it != cur }
    if (others.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            others.forEach { v -> AssistChip(onClick = { onChange(v) }, label = { Text(v) }) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FormulaDialog(title: String, initial: String, textMode: Boolean, onDismiss: () -> Unit, onApply: (String) -> Unit) {
    val ctx = LocalFormula.current
    var tf by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }

    fun insert(s: String, caretBack: Int = 0) {
        val t = tf.text
        val a = tf.selection.min
        val b = tf.selection.max
        val nt = t.substring(0, a) + s + t.substring(b)
        tf = TextFieldValue(nt, TextRange(a + s.length - caretBack))
    }

    val preview: Pair<String, Boolean> = remember(tf.text, ctx) {
        if (tf.text.isBlank()) "" to false
        else try {
            val v = Expr.eval(tf.text, ctx.resolver)
            "= ${v.literal()}  (${v.typeName})" to false
        } catch (e: ExprException) {
            val syntax = Expr.syntaxError(tf.text)
            if (syntax != null) syntax to true else "Valid. Preview: ${e.message}" to false
        } catch (e: Exception) {
            (e.message ?: "Error") to true
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(16.dp).heightIn(max = 560.dp)) {
                Text(if (textMode) "Insert value into \"$title\"" else title, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = tf,
                    onValueChange = { tf = it },
                    label = { Text("Formula") },
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    preview.first,
                    color = if (preview.second) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    if (ctx.locals.isNotEmpty()) {
                        Caption("This macro")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ctx.locals.forEach { n -> SuggestionChip(onClick = { insert("\$$n") }, label = { Text("\$$n") }) }
                        }
                    }
                    if (ctx.globals.isNotEmpty()) {
                        Caption("Global")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ctx.globals.forEach { n -> SuggestionChip(onClick = { insert("\$\$$n") }, label = { Text("\$\$$n") }) }
                        }
                    }
                    Caption("Operators")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("+", "-", "*", "/", "%", "^", "(", ")", "[", "]", ".x", ".y", "==", "!=", "<", ">", "&&", "||", "!", "?", ":", "\"\"")
                            .forEach { op ->
                                OutlinedButton(
                                    onClick = { if (op == "\"\"") insert("\"\"", 1) else insert(if (op.length == 1 && op !in "()[].!") " $op " else op) },
                                    contentPadding = PaddingValues(horizontal = 10.dp),
                                    modifier = Modifier.height(36.dp),
                                ) { Text(op, fontFamily = FontFamily.Monospace) }
                            }
                    }
                    Caption("Functions")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Funcs.help.forEach { sig ->
                            val name = sig.substringBefore('(')
                            SuggestionChip(onClick = { insert("$name()", 1) }, label = { Text(sig, fontSize = 12.sp) })
                        }
                    }
                    Text(
                        "\$name is a variable of this macro, \$\$name is global. Lists: \$l[0], \$l[-1]. Dicts: \$d[\"key\"] or \$d.key. " +
                            "Points: \$p.x, point(x, y). Text: \"...\", + joins text.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Button(
                        enabled = tf.text.isNotBlank() && Expr.syntaxError(tf.text) == null,
                        onClick = { onApply(tf.text.trim()) },
                    ) { Text(if (textMode) "Insert" else "Use") }
                }
            }
        }
    }
}

@Composable
private fun Caption(t: String) {
    Text(t, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
}
