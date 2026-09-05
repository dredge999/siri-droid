package com.siridroid.commands

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import android.telephony.SmsManager
import android.view.KeyEvent
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Handles requests that can be satisfied fully on-device without any AI provider.
 * Returns a spoken reply, or null when the request is not a known command.
 */
class CommandEngine(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun tryHandle(rawText: String): String? {
        val t = rawText.lowercase(Locale.US).trim()
        if (t.isBlank()) return null

        // Time and date first, so "what time is it" never falls through to other matchers.
        if (t.contains("what time") || t.contains("the time") || t == "time") {
            return "It is ${SimpleDateFormat("h:mm a", Locale.US).format(Date())}."
        }
        if (t.contains("today's date") || t.contains("what's the date") || t.contains("what is the date") || t.contains("date")) {
            return "Today is ${SimpleDateFormat("EEEE, MMMM d", Locale.US).format(Date())}."
        }
        if (t.contains("what day") || t.contains("day is it")) {
            return "It's ${SimpleDateFormat("EEEE", Locale.US).format(Date())}."
        }

        return when {
            t.contains("set timer") || t.contains("start a timer") || t.contains("timer for") -> setTimer(t)
            t.contains("set an alarm") || t.contains("set alarm") || t.contains("wake me up") ||
                t.contains("alarm at") || t.contains("alarm for") -> setAlarm(t)
            t.contains("remind me") -> remindMe(t)

            t.startsWith("text ") || t.startsWith("message ") || t.contains("send a message") ||
                t.contains("send a text") -> sendMessage(t)
            t.startsWith("whatsapp ") || t.contains("send a whatsapp") || t.contains(" whatsapp ") -> sendWhatsApp(t)
            t.startsWith("call ") || t.startsWith("phone ") || t.contains("call my ") -> dialContact(t)

            t.contains("navigate to") || t.contains("take me to") || t.contains("directions to") ||
                t.contains("route to") -> navigate(t)
            t.startsWith("search the web") || t.startsWith("search for ") || t.startsWith("google ") -> webSearch(t)

            t.startsWith("convert ") -> convert(t) ?: "Tell me what to convert, like \"convert 5 miles to kilometers\"."
            t.contains("calculate") || t.startsWith("math ") || looksLikeMath(t) -> calculate(t)

            t.startsWith("what is") || t.startsWith("what's") || t.startsWith("who is") -> whatsThis(t)

            t.contains("play") || t.contains("music") || t.contains("song") ||
                t.contains("next track") || t.contains("previous track") -> musicControl(t)

            t.contains("phone number") || t.contains("number for") || t.contains("contact info") -> contactInfo(t)

            t.contains("wifi") || t.contains("wi-fi") -> wifiControl(t)
            t.contains("bluetooth") -> bluetoothControl(t)
            t.contains("airplane mode") -> airplaneControl(t)

            t.contains("flashlight") || t.contains("torch") -> toggleFlashlight()
            t.contains("volume up") -> adjustVolume(1)
            t.contains("volume down") -> adjustVolume(-1)
            t.contains("mute") || t.contains("silent") -> setMuted(true)
            t.contains("unmute") || t.contains("sound on") -> setMuted(false)
            t.startsWith("open ") -> openApp(t.removePrefix("open ").trim())

            t.contains("who are you") -> "I'm your on-device assistant. I can send messages, make calls, set alarms and timers, control music, do math and conversions, open apps, and more."
            t.contains("what can you do") || t.contains("help") -> helpText()
            t.contains("hello") || (t.contains("hi") && t.length < 10) -> "Hello! How can I help?"
            else -> null
        }
    }

    // ------------------------------------------------------------------ messages

    private fun sendMessage(t: String): String {
        val parts = splitRecipientMessage(t) ?: return "Who should I message, and what should I say?"
        val (recipient, message) = parts
        if (message.isBlank()) return "What should I say to $recipient?"
        val number = resolveContact(recipient) ?: phoneIfLooksLikeNumber(recipient)
            ?: return "I couldn't find a contact named $recipient."

        if (hasPermission(android.Manifest.permission.SEND_SMS)) {
            return try {
                SmsManager.getDefault().sendTextMessage(number, null, message, null, null)
                "Message sent to $recipient."
            } catch (e: Exception) {
                openSmsComposer(number, message)
                "I couldn't send that directly, so I opened the message composer for $recipient."
            }
        }
        openSmsComposer(number, message)
        return "I opened the message composer for $recipient. Grant the SMS permission in app settings to send directly."
    }

    private fun sendWhatsApp(t: String): String {
        val parts = splitRecipientMessage(t) ?: return "Who should I message on WhatsApp, and what should I say?"
        val (recipient, message) = parts
        if (message.isBlank()) return "What should I say to $recipient on WhatsApp?"
        val number = resolveContact(recipient) ?: phoneIfLooksLikeNumber(recipient)
            ?: return "I couldn't find a contact named $recipient."
        val digits = number.filter { it.isDigit() }
        return try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$digits?text=${Uri.encode(message)}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
            "Opening WhatsApp to message $recipient."
        } catch (e: Exception) {
            "I couldn't open WhatsApp."
        }
    }

    private fun splitRecipientMessage(t: String): Pair<String, String>? {
        val tail = when {
            t.startsWith("send a message to ") -> t.removePrefix("send a message to ")
            t.startsWith("send a text to ") -> t.removePrefix("send a text to ")
            t.startsWith("send a whatsapp to ") -> t.removePrefix("send a whatsapp to ")
            t.startsWith("message ") -> t.removePrefix("message ")
            t.startsWith("text ") -> t.removePrefix("text ")
            t.startsWith("whatsapp ") -> t.removePrefix("whatsapp ")
            t.contains("send a message") -> t.substringAfter(" to ", "")
            else -> return null
        }.replaceFirst("my ", "").trim()
        if (tail.isEmpty()) return null

        val delim = Regex(" (saying|that) |:").find(tail)
        return if (delim != null) {
            val recipient = tail.substring(0, delim.range.first).trim()
            val message = tail.substring(delim.range.last + 1).trim()
            Pair(recipient, message)
        } else {
            val words = tail.split(' ')
            if (words.isEmpty()) null else Pair(words.first(), words.drop(1).joinToString(" "))
        }
    }

    private fun openSmsComposer(number: String, message: String) {
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number")).apply {
            putExtra("sms_body", message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(i)
    }

    // ------------------------------------------------------------------ calls

    private fun dialContact(t: String): String {
        val name = t
            .removePrefix("call ")
            .removePrefix("phone ")
            .replaceFirst("my ", "")
            .trim()
        val number = resolveContact(name) ?: phoneIfLooksLikeNumber(name)
            ?: return "I couldn't find a contact named $name."
        try {
            val i = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(number)}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
            return "Opening the dialer for $name."
        } catch (e: Exception) {
            return "I couldn't open the dialer."
        }
    }

    private fun contactInfo(t: String): String {
        val m = Regex("(?:what's|what is|who is|give me) (.+?)['’]?s (?:phone )?number").find(t)
            ?: Regex("phone number of (.+)").find(t)
            ?: return "Which contact do you want the number for?"
        val name = m.groupValues[1].trim()
        val number = resolveContact(name) ?: return "I couldn't find a contact named $name."
        return "${name.capitalizeFirst()}'s number is ${formatPhone(number)}."
    }

    private fun formatPhone(number: String): String {
        val digits = number.filter { it.isDigit() }
        return if (digits.length == 10) {
            "(${digits.substring(0, 3)}) ${digits.substring(3, 6)}-${digits.substring(6)}"
        } else number
    }

    // ------------------------------------------------------------ alarms/timers

    private fun setAlarm(t: String): String {
        val time = parseTime(t) ?: return "I couldn't make out a time. Try \"set alarm for 7 in the morning\"."
        val i = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, time.hour)
            putExtra(AlarmClock.EXTRA_MINUTES, time.minute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            putExtra(AlarmClock.EXTRA_MESSAGE, "Alarm")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(i)
            "Alarm set for ${formatTime(time)}."
        } catch (e: Exception) {
            "I couldn't set the alarm."
        }
    }

    private fun setTimer(t: String): String {
        val secs = parseDurationSeconds(t) ?: return "How long? Try \"set a timer for 10 minutes\"."
        val i = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, secs)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            putExtra(AlarmClock.EXTRA_MESSAGE, "Timer")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(i)
            "Timer set for ${describeDuration(secs)}."
        } catch (e: Exception) {
            "I couldn't set a timer."
        }
    }

    private fun remindMe(t: String): String {
        val m = Regex("remind me to (.+)").find(t) ?: return "What should I remind you about?"
        var task = m.groupValues[1].trim()
        var time: TimeSpec? = null

        val timeMatch = timeRegex.find(task)
        if (timeMatch != null) {
            time = parseTime(task)
            task = (task.substring(0, timeMatch.range.first) + task.substring(timeMatch.range.last + 1))
                .trim(' ', ',', 'a', 't', 'o')
                .trim()
        }
        if (task.isBlank()) return "What should I remind you about?"
        if (time == null) {
            val i = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI).apply {
                putExtra(CalendarContract.Events.TITLE, task)
                putExtra(CalendarContract.Events.HAS_ALARM, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                context.startActivity(i)
                "I'll remind you to $task."
            } catch (e: Exception) {
                "I couldn't open the reminder."
            }
        }
        val start = time.toMillis()
        val i = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI).apply {
            putExtra(CalendarContract.Events.TITLE, task)
            putExtra(CalendarContract.Events.HAS_ALARM, true)
            putExtra(CalendarContract.Events.DTSTART, start)
            putExtra(CalendarContract.Events.DTEND, start + 60 * 60 * 1000)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(i)
            "I'll remind you to $task at ${formatTime(time)}."
        } catch (e: Exception) {
            "I couldn't open the reminder."
        }
    }

    private data class TimeSpec(val hour: Int, val minute: Int) {
        fun toMillis(): Long {
            val c = Calendar.getInstance()
            c.set(Calendar.HOUR_OF_DAY, hour)
            c.set(Calendar.MINUTE, minute)
            c.set(Calendar.SECOND, 0)
            c.set(Calendar.MILLISECOND, 0)
            if (c.timeInMillis <= System.currentTimeMillis()) c.add(Calendar.DAY_OF_YEAR, 1)
            return c.timeInMillis
        }
    }

    private val timeRegex =
        Regex("(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm|a\\.m\\.|p\\.m\\.|o'clock|oclock|in the morning|in the afternoon|in the evening)?")

    private fun parseTime(t: String): TimeSpec? {
        // "in 30 minutes" / "for 2 hours"
        Regex("(?:in|for) (\\d+) (minute|minutes|min|hour|hours|hr|hrs)").find(t)?.let { m ->
            val n = m.groupValues[1].toInt()
            val c = Calendar.getInstance()
            if (m.groupValues[2].startsWith("min")) c.add(Calendar.MINUTE, n)
            else c.add(Calendar.HOUR_OF_DAY, n)
            return TimeSpec(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
        }

        var best: MatchResult? = null
        var bestScore = -1
        for (m in timeRegex.findAll(t)) {
            val hour = m.groupValues[1].toIntOrNull() ?: continue
            val minute = m.groupValues[2].toIntOrNull() ?: 0
            if (hour > 23 || minute > 59) continue
            var score = 0
            if (m.groupValues[2].isNotEmpty()) score += 1
            if (m.groupValues[3].isNotEmpty()) score += 2
            if (score > bestScore) {
                best = m
                bestScore = score
            }
        }
        val m = best ?: return null
        var hour = m.groupValues[1].toInt()
        val minute = m.groupValues[2].toIntOrNull() ?: 0
        when (m.groupValues[3].lowercase()) {
            "pm", "p.m." -> if (hour < 12) hour += 12
            "am", "a.m." -> if (hour == 12) hour = 0
            "in the evening", "in the afternoon" -> if (hour < 12) hour += 12
            "in the morning" -> if (hour == 12) hour = 0
        }
        return TimeSpec(hour, minute)
    }

    private fun parseDurationSeconds(t: String): Long? {
        val m = Regex("(?:for|in|of) (\\d+) (second|seconds|sec|minute|minutes|min|hour|hours|hr|hrs)").find(t)
            ?: return null
        val n = m.groupValues[1].toLong()
        return when (m.groupValues[2]) {
            "second", "seconds", "sec" -> n
            "minute", "minutes", "min" -> n * 60
            else -> n * 3600
        }
    }

    private fun formatTime(time: TimeSpec): String {
        val h = time.hour % 12
        val display = if (h == 0) 12 else h
        val suffix = if (time.hour < 12) "am" else "pm"
        return if (time.minute == 0) "$display $suffix"
        else "$display:${time.minute.toString().padStart(2, '0')} $suffix"
    }

    private fun describeDuration(seconds: Long): String {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return buildList {
            if (h > 0) add("$h hour${if (h > 1) "s" else ""}")
            if (m > 0) add("$m minute${if (m > 1) "s" else ""}")
            if (s > 0) add("$s second${if (s > 1) "s" else ""}")
        }.joinToString(" ").ifBlank { "0 seconds" }
    }

    // ------------------------------------------------------- music and content

    private fun musicControl(t: String): String {
        return when {
            t.contains("pause") -> mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE, "Pausing music.")
            t.contains("stop music") -> mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE, "Stopping music.")
            t.contains("next") -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT, "Next track.")
            t.contains("previous") || t.contains("last") -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "Previous track.")
            t.contains("play") -> {
                val q = t.removePrefix("play").trim()
                if (q.isBlank() || q.contains("music") || q.contains("song")) {
                    mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "Playing music.")
                } else {
                    openSpotifySearch(q)
                }
            }
            else -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "Playing music.")
        }
    }

    private fun mediaKey(keyCode: Int, reply: String): String {
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        return reply
    }

    private fun openSpotifySearch(query: String): String {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:$query"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (context.packageManager.resolveActivity(i, 0) != null) {
            context.startActivity(i)
            "Playing $query on Spotify."
        } else {
            webSearch("play $query on spotify")
        }
    }

    private fun navigate(t: String): String {
        val m = Regex("(?:navigate to|take me to|directions to|route to) (.+)").find(t)
            ?: return "Where would you like to go?"
        val place = m.groupValues[1].trim()
        return try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(place)}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
            "Opening directions to $place."
        } catch (e: Exception) {
            "I couldn't open maps."
        }
    }

    private fun webSearch(t: String): String {
        var q = t
        for (p in listOf("search the web for", "search for", "google", "what is", "what's", "who is")) {
            if (q.startsWith(p)) {
                q = q.removePrefix(p).trim()
                break
            }
        }
        q = q.trim(' ', '?', '.')
        val i = Intent(Intent.ACTION_WEB_SEARCH).apply {
            putExtra(SearchManager.QUERY, q.ifBlank { t })
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(i)
        return "Searching the web for $q."
    }

    private fun whatsThis(t: String): String {
        var q = t
        for (p in listOf("what is", "what's", "who is")) {
            if (q.startsWith(p)) {
                q = q.removePrefix(p).trim()
                break
            }
        }
        q = q.trimEnd('?')
        if (looksLikeMath(q)) return calculate(q)
        convert(q)?.let { return it }
        if (t.startsWith("who is")) {
            resolveContact(q)?.let { return "${q.capitalizeFirst()}'s number is ${formatPhone(it)}." }
        }
        if (q.contains("your name") || q.contains("yourself")) {
            return "I'm your on-device assistant. Say \"Hey Siri\" followed by a request, or tap Talk."
        }
        return webSearch(t)
    }

    // ------------------------------------------------------------ math/convert

    private fun looksLikeMath(s: String): Boolean =
        s.any { it.isDigit() } && (
            s.any { it in "+-*/×÷" } ||
                s.contains("plus") || s.contains("minus") || s.contains("times") ||
                s.contains("divided") || s.contains("multiplied")
            )

    private fun calculate(t: String): String {
        var expr = t
        for (p in listOf("calculate", "compute", "what is", "what's", "math")) {
            if (expr.startsWith(p)) {
                expr = expr.removePrefix(p).trim()
                break
            }
        }
        expr = expr
            .trimEnd('?')
            .replace("divided by", "/")
            .replace("multiplied by", "*")
            .replace("times", "*")
            .replace("plus", "+")
            .replace("minus", "-")
            .replace("×", "*")
            .replace("÷", "/")
            .replace("x", "*")
            .replace("X", "*")
        val v = evaluate(expr) ?: return "I couldn't calculate that."
        return "That equals ${formatNumber(v)}."
    }

    private fun evaluate(raw: String): Double? {
        val allowed = "0123456789+-*/(). "
        if (raw.isBlank() || raw.any { it !in allowed }) return null
        val s = raw.filter { it != ' ' }
        if (s.isEmpty()) return null
        return try {
            ExprParser(s).parse()
        } catch (e: Exception) {
            null
        }
    }

    private class ExprParser(private val s: String) {
        private var pos = 0

        fun parse(): Double {
            val v = parseAdd()
            if (pos != s.length) throw IllegalArgumentException()
            return v
        }

        private fun parseAdd(): Double {
            var v = parseMul()
            while (true) {
                if (pos < s.length && s[pos] == '+') { pos++; v += parseMul() }
                else if (pos < s.length && s[pos] == '-') { pos++; v -= parseMul() }
                else return v
            }
        }

        private fun parseMul(): Double {
            var v = parsePrimary()
            while (true) {
                if (pos < s.length && s[pos] == '*') { pos++; v *= parsePrimary() }
                else if (pos < s.length && s[pos] == '/') {
                    pos++
                    val d = parsePrimary()
                    if (d == 0.0) throw ArithmeticException()
                    v /= d
                } else return v
            }
        }

        private fun parsePrimary(): Double {
            if (pos < s.length && s[pos] == '(') {
                pos++
                val v = parseAdd()
                if (pos >= s.length || s[pos] != ')') throw IllegalArgumentException()
                pos++
                return v
            }
            if (pos < s.length && (s[pos] == '-' || s[pos] == '+')) {
                val sign = if (s[pos] == '-') -1.0 else 1.0
                pos++
                return sign * parsePrimary()
            }
            val start = pos
            while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
            if (start == pos) throw IllegalArgumentException()
            return s.substring(start, pos).toDouble()
        }
    }

    // ------------------------------------------------------------- conversions

    private enum class ConvUnit(
        val label: String,
        val aliases: List<String>,
        val category: String,
        val toBase: (Double) -> Double,
        val fromBase: (Double) -> Double,
    ) {
        KM("kilometers", listOf("km", "kilometer", "kilometers", "kilometre", "kilometres"), "length", { it * 1000 }, { it / 1000 }),
        MI("miles", listOf("mi", "mile", "miles"), "length", { it * 1609.344 }, { it / 1609.344 }),
        M("meters", listOf("m", "meter", "meters", "metre", "metres"), "length", { it }, { it }),
        FT("feet", listOf("ft", "foot", "feet"), "length", { it * 0.3048 }, { it / 0.3048 }),
        IN("inches", listOf("inch", "inches"), "length", { it * 0.0254 }, { it / 0.0254 }),
        KG("kilograms", listOf("kg", "kilogram", "kilograms"), "mass", { it }, { it }),
        LB("pounds", listOf("lb", "lbs", "pound", "pounds"), "mass", { it * 0.45359237 }, { it / 0.45359237 }),
        G("grams", listOf("g", "gram", "grams"), "mass", { it / 1000 }, { it * 1000 }),
        OZ("ounces", listOf("oz", "ounce", "ounces"), "mass", { it * 0.028349523125 }, { it / 0.028349523125 }),
        C("celsius", listOf("c", "celsius", "centigrade"), "temperature", { it }, { it }),
        F("fahrenheit", listOf("f", "fahrenheit"), "temperature", { (it - 32) * 5 / 9 }, { it * 9 / 5 + 32 }),
        L("liters", listOf("l", "liter", "liters", "litre", "litres"), "volume", { it }, { it }),
        ML("milliliters", listOf("ml", "milliliter", "milliliters", "millilitre", "millilitres"), "volume", { it / 1000 }, { it * 1000 }),
        GAL("gallons", listOf("gal", "gallon", "gallons"), "volume", { it * 3.785411784 }, { it / 3.785411784 }),
    }

    private fun convert(t: String): String? {
        val m = Regex("(?:convert |what is |what's )?(\\d+(?:\\.\\d+)?) ([a-z]+) (?:to|in) ([a-z]+)", RegexOption.IGNORE_CASE)
            .find(t) ?: return null
        val value = m.groupValues[1].toDouble()
        val from = matchUnit(m.groupValues[2].lowercase()) ?: return null
        val to = matchUnit(m.groupValues[3].lowercase()) ?: return null
        if (from.category != to.category) {
            return "I can't convert ${from.label} to ${to.label}."
        }
        val result = to.fromBase(from.toBase(value))
        return "${formatNumber(value)} ${from.label} is ${formatNumber(result)} ${to.label}."
    }

    private fun matchUnit(token: String): ConvUnit? {
        ConvUnit.entries.firstOrNull { token in it.aliases }?.let { return it }
        return ConvUnit.entries.firstOrNull { u ->
            u.aliases.any { a -> a.length >= 2 && token.length >= a.length && token.contains(a) }
        }
    }

    private fun formatNumber(v: Double): String {
        val rounded = Math.round(v * 10000.0) / 10000.0
        return if (rounded == Math.floor(rounded) && !rounded.isInfinite()) {
            rounded.toLong().toString()
        } else rounded.toString()
    }

    // ------------------------------------------------------------- contacts

    private fun resolveContact(name: String): String? {
        if (!hasPermission(android.Manifest.permission.READ_CONTACTS)) return null
        val n = name.replaceFirst("my ", "").trim().lowercase(Locale.US)
        if (n.isBlank()) return null
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val numberCol = ContactsContract.CommonDataKinds.Phone.NUMBER
        val nameCol = ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
        context.contentResolver.query(
            uri,
            arrayOf(numberCol),
            "$nameCol LIKE ?",
            arrayOf("%$n%"),
            null,
        )?.use { c ->
            if (c.moveToFirst()) return c.getString(0)?.replace(" ", "")
        }
        return null
    }

    private fun phoneIfLooksLikeNumber(s: String): String? {
        if (s.isEmpty()) return null
        val allowed = s.all { it.isDigit() || it in "+-() ." }
        return if (allowed && s.any { it.isDigit() }) s.replace(" ", "") else null
    }

    private fun hasPermission(permission: String): Boolean =
        context.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED

    // --------------------------------------------------------------- hardware

    private var torchOn = false

    private fun toggleFlashlight(): String {
        return try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return "I couldn't find a flashlight on this device."
            torchOn = !torchOn
            cm.setTorchMode(id, torchOn)
            if (torchOn) "Flashlight on." else "Flashlight off."
        } catch (e: Exception) {
            "Sorry, I couldn't control the flashlight."
        }
    }

    private fun adjustVolume(dir: Int): String {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val target = (cur + dir * 2).coerceIn(0, max)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        return "Volume ${if (dir > 0) "up" else "down"} to ${(target * 100) / max} percent."
    }

    private fun setMuted(muted: Boolean): String {
        audioManager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            if (muted) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE,
            0,
        )
        return if (muted) "Muted." else "Sound on."
    }

    private fun wifiControl(t: String): String {
        val turnOn = t.contains("turn on") || t.contains("enable") || t.startsWith("on ")
        val turnOff = t.contains("turn off") || t.contains("disable")
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        if (hasPermission(android.Manifest.permission.CHANGE_WIFI_STATE)) {
            return try {
                when {
                    turnOn && !wm.isWifiEnabled -> {
                        wm.isWifiEnabled = true
                        "Turning Wi-Fi on."
                    }
                    turnOff && wm.isWifiEnabled -> {
                        wm.isWifiEnabled = false
                        "Turning Wi-Fi off."
                    }
                    else -> "Wi-Fi is already ${if (wm.isWifiEnabled) "on" else "off"}."
                }
            } catch (e: Exception) {
                openPanel(Settings.Panel.ACTION_WIFI, Settings.ACTION_WIFI_SETTINGS, "Wi-Fi")
            }
        }
        return openPanel(Settings.Panel.ACTION_WIFI, Settings.ACTION_WIFI_SETTINGS, "Wi-Fi")
    }

    private fun bluetoothControl(t: String): String {
        return try {
            context.startActivity(
                Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            "Opening Bluetooth settings."
        } catch (e: Exception) {
            "I couldn't open the Bluetooth settings."
        }
    }

    private fun airplaneControl(t: String): String {
        return try {
            context.startActivity(
                Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            "Opening airplane mode settings."
        } catch (e: Exception) {
            "I couldn't open the settings."
        }
    }

    private fun openPanel(panel: String, fallback: String, label: String): String {
        val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) panel else fallback
        return try {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opening $label settings."
        } catch (e: Exception) {
            "I couldn't open the $label settings."
        }
    }

    // ------------------------------------------------------------------- apps

    private fun openApp(name: String): String {
        val normalized = name.lowercase(Locale.US)
        val packageMap = mapOf(
            "youtube" to "com.google.android.youtube",
            "spotify" to "com.spotify.music",
            "chrome" to "com.android.chrome",
            "browser" to "com.android.chrome",
            "camera" to "com.android.camera",
            "settings" to "com.android.settings",
            "phone" to "com.android.dialer",
            "messages" to "com.android.messaging",
            "maps" to "com.google.android.apps.maps",
            "gmail" to "com.google.android.gm",
            "whatsapp" to "com.whatsapp",
            "calculator" to "com.google.android.calculator",
            "calendar" to "com.google.android.calendar",
        )
        val pkg = packageMap[normalized]

        val launch = if (pkg != null) {
            context.packageManager.getLaunchIntentForPackage(pkg)
        } else {
            findAppByName(normalized)
        }
        if (launch == null) return "I couldn't find an app called $name."
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return "Opening $name."
    }

    private fun findAppByName(normalized: String): Intent? {
        val pm = context.packageManager
        val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(launchIntent, 0)
        val match = resolved.firstOrNull { act ->
            val label = runCatching {
                pm.getApplicationLabel(act.activityInfo.applicationInfo).toString()
            }.getOrNull()
            label != null && label.lowercase(Locale.US).contains(normalized)
        } ?: return null
        return Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(match.activityInfo.packageName, match.activityInfo.name)
    }

    private fun helpText(): String =
        "Here's what I can do on this device: " +
            "send a message or WhatsApp to a contact, call someone, set an alarm or timer, " +
            "remind you of something, play, pause, or skip music, open an app, get directions, " +
            "search the web, calculate math, convert units, control the flashlight, volume, and Wi-Fi, " +
            "and tell you the time, date, or a contact's number. " +
            "Enable an AI provider in Settings to ask me anything else."

    private fun String.capitalizeFirst(): String =
        if (isEmpty()) this else this.substring(0, 1).uppercase(Locale.US) + this.substring(1)
}