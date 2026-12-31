package local.clilauncher

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer

/** Calls and texts for CLI Watch, without the phone's screen. [Watch] asks who is meant before it uses anything here. */
object People {
    data class Person(val name: String, val kind: String, val number: String) { val label get() = listOf(name, kind, number).filter { it.isNotEmpty() }.joinToString(" ") }

    val needed = listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE, Manifest.permission.SEND_SMS)
    fun may(c: Context, p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    fun missing(c: Context) = needed.filter { !may(c, it) }

    private val number = Regex("\\+?[\\d ()-]{3,20}")
    /** A number as it was said, or null when it is a name. */
    fun number(s: String): String? = Speech.digits(s).trim().takeIf { number.matches(it) }?.filter { it.isDigit() || it == '+' }?.takeIf { it.length >= 3 }

    private fun words(s: String) = Regex("[\\p{L}\\p{N}]+").findAll(Normalizer.normalize(s, Normalizer.Form.NFKD).replace(Regex("['’]|\\p{Mn}"), "").lowercase()).map { it.value }.toList()
    /** Whether every one of these words is a whole word of the name, so that "Sam will" is not Sam Williams. */
    fun same(who: String, name: String): Boolean { val w = words(who); return w.isNotEmpty() && words(name).containsAll(w) }

    /** Contacts with a number, those with exactly these words before those that only start like them, and mobiles first. Empty without permission. */
    fun find(c: Context, who: String, exactly: Boolean): List<Person> {
        if (who.isBlank() || !may(c, Manifest.permission.READ_CONTACTS)) return emptyList()
        val P = ContactsContract.CommonDataKinds.Phone.TYPE; val out = LinkedHashMap<String, Pair<Person, Boolean>>()
        runCatching {
            c.contentResolver.query(Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(who)),
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER, P, ContactsContract.CommonDataKinds.Phone.LABEL), null, null, null)?.use {
                while (it.moveToNext()) {
                    val n = it.getString(1)?.trim().orEmpty(); if (n.isEmpty()) continue
                    val type = it.getInt(2); val kind = ContactsContract.CommonDataKinds.Phone.getTypeLabel(c.resources, type, it.getString(3)).toString().lowercase()
                    out.putIfAbsent(n.filter { d -> d.isDigit() || d == '+' }, Person(it.getString(0).orEmpty(), kind, n) to (type == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE))
                }
            }
        }
        val all = out.values.sortedByDescending { it.second }.map { it.first }; val right = all.filter { same(who, it.name) }
        return if (exactly || right.isNotEmpty()) right else all
    }

    /** Android hands emergency numbers to the phone's own dialler, which can't be used from the watch, so it must not look as if help was called. */
    fun emergency(c: Context, n: String): Boolean { val d = n.filter { it.isDigit() || it == '+' }; return d in setOf("000", "112", "911", "999", "106") || runCatching { c.getSystemService(TelephonyManager::class.java).isEmergencyNumber(d) }.getOrDefault(false) }

    fun call(c: Context, p: Person, speaker: Boolean): String {
        if (!may(c, Manifest.permission.CALL_PHONE)) return ALLOW
        return try {
            c.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", p.number, null), Bundle().apply { if (speaker) putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, true) })
            "calling ${p.name.ifEmpty { p.number }}" + if (speaker) ", on the phone's speaker" else ""
        } catch (e: Exception) { "The phone did not make the call: ${e.message ?: e.javaClass.simpleName}" }
    }

    const val ALLOW = "Allow it on the phone first: options, watch, calls and texts."
    /** Sends it and says what the phone network made of it, so that a text that failed is never said to be sent. */
    suspend fun text(c: Context, p: Person, words: String): String {
        if (!may(c, Manifest.permission.SEND_SMS)) return ALLOW
        val app = c.applicationContext; val to = p.name.ifEmpty { p.number }; val action = "${app.packageName}.TEXTED.${System.nanoTime()}"
        val done = CompletableDeferred<Boolean>(); var left = 1
        val heard = object : BroadcastReceiver() { override fun onReceive(x: Context, i: Intent) { if (resultCode != android.app.Activity.RESULT_OK) done.complete(false) else if (--left == 0) done.complete(true) } }
        app.registerReceiver(heard, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
        try {
            val sms = app.getSystemService(SmsManager::class.java); val parts = sms.divideMessage(words); left = parts.size
            sms.sendMultipartTextMessage(p.number, null, parts, ArrayList(parts.indices.map { PendingIntent.getBroadcast(app, it, Intent(action).setPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT) }), null)
            return when (withTimeoutOrNull(20_000) { done.await() }) { true -> "sent to $to: $words"; false -> "NOT sent to $to. The phone could not send it."; null -> "Not known if it was sent to $to. Check on the phone before you send it again." }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { return "NOT sent to $to: ${e.message ?: e.javaClass.simpleName}" } finally { runCatching { app.unregisterReceiver(heard) } }
    }
}
