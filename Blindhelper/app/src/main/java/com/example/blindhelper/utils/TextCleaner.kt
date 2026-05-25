package com.example.blindhelper.utils

import java.util.regex.Pattern

object TextCleaner {

    // Regex patterns for individual components
    private val TIME_REGEX = "(?:[0-1]?[0-9]|2[0-3])[:.][0-5][0-9](?:[:.][0-5][0-9])?(?:\\s?(?:AM|PM|am|pm))?"
    private val BATTERY_REGEX = "\\d{1,3}%?"
    private val NETWORK_REGEX = "(?:4G|5G|WIFI|HD|LTE|VOLTE|[0-9.]+\\s?[KMGT]?B/s)[+]?"
    private val STATUS_BAR_WORD_REGEX = "(?:下午|上午|中午|凌晨|傍晚|昨天|今天|明天|周[一二三四五六日]|星期[一二三四五六日]|中国移动|中国联通|中国电信)"
    
    // Combined regex for checking if a line is composed ONLY of status bar components
    // Matches lines like "12:30 5G 80%" or "下午 4G"
    // Allows whitespace and simple separators like | or - between components
    private val STATUS_BAR_LINE_PATTERN = Pattern.compile(
        "^(\\s*($TIME_REGEX|$BATTERY_REGEX|$NETWORK_REGEX|$STATUS_BAR_WORD_REGEX|[:|\\-.])\\s*)+$", 
        Pattern.CASE_INSENSITIVE
    )

    // Regex for exact match of single components (kept for backward compatibility and strict filtering)
    private val TIME_PATTERN = Pattern.compile("^$TIME_REGEX$")
    private val BATTERY_PATTERN = Pattern.compile("^$BATTERY_REGEX$")
    private val NETWORK_PATTERN = Pattern.compile("^$NETWORK_REGEX$", Pattern.CASE_INSENSITIVE)
    
    // Matches lines that are just symbols or punctuation
    private val NOISE_CHARS_PATTERN = Pattern.compile("^[!@#$%^&*(),.?\":{}|<>\\-=_+\\/\\\\]+$") 
    
    // Matches short alphanumeric noise (like "a", "1", "ab") but keeps Chinese chars
    private val SHORT_ALPHANUM_PATTERN = Pattern.compile("^[a-zA-Z0-9]{1,2}$")

    fun cleanOcrResult(rawText: String): String {
        if (rawText.isBlank()) return ""

        val lines = rawText.split("\n")
        val cleanedLines = lines.map { it.trim() }.filter { trimmed ->
            // 1. Filter empty lines
            if (trimmed.isEmpty()) return@filter false
            
            // 2. Filter lines that look like a Status Bar (combination of time, battery, network, etc.)
            // This catches "12:30 5G" or "HD 80%" in one go.
            if (STATUS_BAR_LINE_PATTERN.matcher(trimmed).matches()) {
                // Double check: if it's just a number like "2023", don't filter it (might be year)
                // But if it has ":" or "%" or "G" or "HD", it's definitely status bar noise.
                if (trimmed.matches(Regex("^\\d{4}$"))) return@filter true // Keep 4-digit years
                
                // If it's a very short number (1-3 digits), filter it (likely battery or clock fragment)
                if (trimmed.matches(Regex("^\\d{1,3}$"))) return@filter false
                
                return@filter false
            }
            
            // 3. Filter strict single patterns (just in case the combined one missed something)
            if (TIME_PATTERN.matcher(trimmed).matches()) return@filter false
            
            if (BATTERY_PATTERN.matcher(trimmed).matches()) {
                if (trimmed.contains("%")) return@filter false
                if (trimmed.length <= 3) return@filter false
            }
            
            if (NETWORK_PATTERN.matcher(trimmed).matches()) return@filter false
            
            // 4. Filter symbols
            if (NOISE_CHARS_PATTERN.matcher(trimmed).matches()) return@filter false
            
            // 5. Filter short noise but PRESERVE Chinese/Japanese/Korean
            if (SHORT_ALPHANUM_PATTERN.matcher(trimmed).matches()) return@filter false

            true
        }

        return cleanedLines.joinToString("\n")
    }
    
    // Helper to clean Markdown from Summary text
    fun cleanSummary(summary: String): String {
        return summary
            .replace(Regex("[*#\\-`>_]"), "") // Remove markdown symbols
            .replace(Regex("\n\\s*\\d+\\.\\s*"), "\n") // Remove list numbers like "1. ", "2. "
            .replace(Regex("\n+"), "\n") // Collapse multiple newlines
            .trim()
    }
}
