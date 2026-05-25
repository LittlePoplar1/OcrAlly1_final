package com.example.ocrally1.utils

import java.util.regex.Pattern

object TextCleaner {

    private val TIME_REGEX = "(?:[0-1]?[0-9]|2[0-3])[:.][0-5][0-9](?:[:.][0-5][0-9])?(?:\\s?(?:AM|PM|am|pm))?"
    private val BATTERY_REGEX = "\\d{1,3}%" // More strict, require %
    private val NETWORK_REGEX = "(?:4G|5G|WIFI|HD|LTE|VOLTE|VoLTE|[0-9.]+\\s?[KMGT]?B/s|K/s|M/s)[+]?"
    private val STATUS_BAR_WORD_REGEX = "(?:下午|上午|中午|凌晨|傍晚|昨天|今天|明天|周[一二三四五六日]|星期[一二三四五六日]|中国移动|中国联通|中国电信|移动|联通|电信|无服务|无SIM卡)"
    
    private val TIME_PATTERN = Pattern.compile("^$TIME_REGEX$")
    private val BATTERY_PATTERN = Pattern.compile("^$BATTERY_REGEX$")
    private val NETWORK_PATTERN = Pattern.compile("^$NETWORK_REGEX$", Pattern.CASE_INSENSITIVE)
    private val STATUS_BAR_WORD_PATTERN = Pattern.compile("^$STATUS_BAR_WORD_REGEX$")
    
    private val NOISE_CHARS_PATTERN = Pattern.compile("^[!@#$%^&*(),.?\":{}|<>\\-=_+\\/\\\\]+$") 
    
    private val SHORT_ALPHANUM_PATTERN = Pattern.compile("^[a-zA-Z0-9]{1,2}$")

    fun cleanOcrResult(rawText: String): String {
        if (rawText.isBlank()) return ""

        val lines = rawText.split("\n")
        
        // Remove the first few lines if they look like status bar info
        var startIndex = 0
        for (i in 0 until minOf(3, lines.size)) {
            val trimmed = lines[i].trim()
            if (isStatusBarInfo(trimmed)) {
                startIndex = i + 1
            } else {
                break
            }
        }

        val cleanedLines = lines.subList(startIndex, lines.size).map { it.trim() }.filter { trimmed ->
            if (trimmed.isEmpty()) return@filter false
            
            if (isStatusBarInfo(trimmed)) return@filter false
            
            if (NOISE_CHARS_PATTERN.matcher(trimmed).matches()) return@filter false
            
            if (SHORT_ALPHANUM_PATTERN.matcher(trimmed).matches()) return@filter false

            true
        }

        return cleanedLines.joinToString("\n")
    }
    
    private fun isStatusBarInfo(text: String): Boolean {
        if (text.isBlank()) return false
        
        // Single matchers
        if (TIME_PATTERN.matcher(text).matches()) return true
        if (BATTERY_PATTERN.matcher(text).matches()) return true
        if (NETWORK_PATTERN.matcher(text).matches()) return true
        if (STATUS_BAR_WORD_PATTERN.matcher(text).matches()) return true
        
        // Combined matchers (e.g. "12:00 100%")
        val parts = text.split(Regex("\\s+"))
        if (parts.size > 1 && parts.size <= 4) {
            val allPartsAreStatusInfo = parts.all { part ->
                TIME_PATTERN.matcher(part).matches() ||
                BATTERY_PATTERN.matcher(part).matches() ||
                NETWORK_PATTERN.matcher(part).matches() ||
                STATUS_BAR_WORD_PATTERN.matcher(part).matches() ||
                part.matches(Regex("^[0-9]+$")) // Allow bare numbers in combined strings (might be network speed)
            }
            if (allPartsAreStatusInfo) return true
        }
        
        return false
    }
    
    fun cleanSummary(summary: String): String {
        return summary
            .replace(Regex("[*#\\-`>_]"), "")
            .replace(Regex("\n\\s*\\d+\\.\\s*"), "\n")
            .replace(Regex("\n+"), "\n")
            .trim()
    }
}