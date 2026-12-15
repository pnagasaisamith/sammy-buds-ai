package ai.sammybuds.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract

/** Contacts and calls. Phone numbers and names stay on the phone; nothing here goes to any server. */
object Contacts {
    private fun has(ctx: Context, p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    /** Name of the saved contact for this number, or null. */
    fun nameFor(ctx: Context, number: String): String? {
        if (!has(ctx, Manifest.permission.READ_CONTACTS)) return null
        return runCatching {
            ctx.contentResolver.query(Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), "").trim()

    /** Best contact for a spoken name: exact, then starts-with, then contains. Returns name to number. */
    fun find(ctx: Context, spoken: String): Pair<String, String>? {
        if (!has(ctx, Manifest.permission.READ_CONTACTS)) return null
        val q = norm(spoken); if (q.isEmpty()) return null
        val rows = mutableListOf<Pair<String, String>>()
        runCatching {
            ctx.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.IS_PRIMARY),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%${q.split(" ").first()}%"), null)?.use { c ->
                while (c.moveToNext()) rows += c.getString(0) to c.getString(1)
            }
        }
        fun score(n: String): Int { val x = norm(n); return when { x == q -> 3; x.startsWith(q) -> 2; x.contains(q) -> 1; else -> 0 } }
        return rows.filter { score(it.first) > 0 }.maxByOrNull { score(it.first) }
    }

    /** Places the call. Needs the Phone permission; opens the dialer for you if it isn't granted. */
    fun call(ctx: Context, spoken: String): String {
        val hit = find(ctx, spoken) ?: return "I couldn't find $spoken in your contacts."
        val uri = Uri.parse("tel:" + Uri.encode(hit.second))
        val granted = has(ctx, Manifest.permission.CALL_PHONE)
        val i = Intent(if (granted) Intent.ACTION_CALL else Intent.ACTION_DIAL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (runCatching { ctx.startActivity(i) }.isSuccess) "Calling ${hit.first}." else "I couldn't start the call."
    }
}

/** The caller shown in the system's incoming-call banner (for numbers that are not saved contacts, e.g. a caller-ID app's name). */
object LastCall { @Volatile var title: String? = null; @Volatile var at = 0L }
