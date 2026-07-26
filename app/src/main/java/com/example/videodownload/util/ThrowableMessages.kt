package com.example.videodownload.util

/** 汇总异常链上全部去重后的消息；均为空时退回异常类名。 */
fun Throwable.detailedMessage(): String {
    val messages = generateSequence(this) { it.cause }
        .mapNotNull { it.message?.takeIf(String::isNotBlank) }
        .distinct()
        .toList()
    return messages.joinToString("：").ifBlank { javaClass.simpleName }
}
