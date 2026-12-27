package app.sliver.launcher.system

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import app.sliver.launcher.SliverApp
import app.sliver.launcher.data.GitHubUpdater
import java.io.File
import java.io.OutputStream

internal data class UpdatePackage(
    val name: String,
    val version: String,
    val code: Long,
    val signers: Set<Signature>,
)

internal interface UpdateSession : AutoCloseable {
    val id: Int
    suspend fun write(copy: suspend (OutputStream) -> Unit)
    fun commit()
    fun abandon()
}

internal data class UpdateSessionState(val id: Int, val automatic: Boolean, val waiting: Boolean = false)

internal interface UpdateInstaller {
    fun canInstall(): Boolean
    fun installed(): UpdatePackage?
    fun archive(file: File): UpdatePackage?
    fun recoverSession(): UpdateSessionState?
    fun abandon(id: Int)
    fun open(size: Long, automatic: Boolean): UpdateSession
}

internal class AndroidUpdateInstaller(private val context: Context) : UpdateInstaller {
    private val manager get() = context.packageManager
    private val installer get() = manager.packageInstaller
    override fun canInstall() = manager.canRequestPackageInstalls()

    @Suppress("DEPRECATION")
    override fun installed(): UpdatePackage? =
        manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).identity()

    @Suppress("DEPRECATION")
    override fun archive(file: File): UpdatePackage? {
        // Android 9 only collects archive signing details when GET_SIGNATURES is also set.
        val flags = PackageManager.GET_SIGNING_CERTIFICATES or
            (if (Build.VERSION.SDK_INT == 28) PackageManager.GET_SIGNATURES else 0)
        return manager.getPackageArchiveInfo(file.path, flags)?.identity()
    }

    private fun PackageInfo.identity(): UpdatePackage? {
        return UpdatePackage(packageName, versionName ?: return null, longVersionCode,
            signingInfo?.apkContentsSigners.orEmpty().toSet())
    }

    override fun recoverSession(): UpdateSessionState? {
        var active: UpdateSessionState? = null
        for (session in installer.mySessions.filter { it.appPackageName == context.packageName }) {
            val committed = if (Build.VERSION.SDK_INT >= 29) session.isCommitted else session.isSealed
            if (session.isActive && committed) {
                val automatic = Build.VERSION.SDK_INT >= 31 &&
                    session.requireUserAction == PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
                active = UpdateSessionState(session.sessionId, automatic)
            } else abandon(session.sessionId)
        }
        return active
    }

    override fun abandon(id: Int) {
        try {
            installer.abandonSession(id)
        } catch (_: Exception) {
        }
    }

    override fun open(size: Long, automatic: Boolean): UpdateSession {
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(size)
            if (Build.VERSION.SDK_INT >= 31) {
                setRequireUserAction(if (automatic) PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
                    else PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }
        }
        val id = installer.createSession(params)
        val session = try {
            installer.openSession(id)
        } catch (e: Exception) {
            abandon(id)
            throw e
        }
        return object : UpdateSession {
            override val id = id
            override suspend fun write(copy: suspend (OutputStream) -> Unit) {
                session.openWrite("base.apk", 0, size).use { output ->
                    copy(output)
                    session.fsync(output)
                }
            }

            override fun commit() {
                val intent = Intent(context, UpdateInstallResult::class.java).setAction(UpdateInstallResult.ACTION)
                val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val pending = PendingIntent.getBroadcast(context, id, intent, flags)
                try {
                    session.commit(pending.intentSender)
                } catch (e: Exception) {
                    pending.cancel()
                    throw e
                }
            }

            override fun abandon() = session.abandon()
            override fun close() = session.close()
        }
    }
}

class UpdateInstallResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val updater = (context.applicationContext as? SliverApp)?.updater as? GitHubUpdater ?: return
        val pending = goAsync()
        updater.installResult(intent).invokeOnCompletion { pending.finish() }
    }

    internal companion object {
        const val ACTION = "app.sliver.launcher.UPDATE_INSTALL_RESULT"
    }
}
