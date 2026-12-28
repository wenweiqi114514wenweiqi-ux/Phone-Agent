package com.phoneagent.exec

/**
 * Shell 单引号转义：把任意字符串包成 shell 单引号字面量。
 * 单引号内除 ' 外所有字符都是字面量（含 ; | & > < ` $ 空格 通配符 换行），
 * 内部的 ' 用 '\'' 闭合-转义-重开 处理。比黑名单删字符可靠得多。
 */
object ShellQuote {
    fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}