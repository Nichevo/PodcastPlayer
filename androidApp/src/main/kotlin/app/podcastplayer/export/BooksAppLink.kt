package app.podcastplayer.export

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Process
import app.podcastplayer.data.SettingsStore
import kotlinx.coroutines.runBlocking

/**
 * Lets the books app on this phone use the Dropbox connection made here, so you don't have to
 * connect it again. Only an app signed with the same key gets an answer.
 */
class BooksAppLink : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val context = context ?: return null
        val caller = Binder.getCallingUid()
        if (caller != Process.myUid() && context.packageManager.checkSignatures(caller, Process.myUid()) != PackageManager.SIGNATURE_MATCH) throw SecurityException("Only for the books app")
        val s = runBlocking { SettingsStore(context.applicationContext).current().export }
        return MatrixCursor(arrayOf("app_key", "refresh_token")).apply { if (s.dropboxConnected) addRow(arrayOf(s.dropboxAppKey, s.dropboxRefreshToken)) }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
