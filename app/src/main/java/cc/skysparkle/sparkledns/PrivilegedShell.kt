package cc.skysparkle.sparkledns

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.system.exitProcess

private const val TAG = "SkysparkleDNS"

// Result of a shell command: exit code and everything it printed
class ShellResult(val code: Int, val output: String) {
    val ok get() = code == 0

    // A short reason for a message to the user
    val error get() = output.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() } ?: "exit code $code"
}

// Commands as root through su (Magisk, KernelSU, APatch). The su app asks the user the first time.
object RootShell {
    // Long enough for the user to answer the su prompt
    private const val TIMEOUT_S = 60L

    fun available(): Boolean = run("id").let { it.ok && "uid=0" in it.output }

    fun run(script: String): ShellResult = try {
        val process = ProcessBuilder("su").redirectErrorStream(true).start()
        process.outputStream.bufferedWriter().use {
            it.write(script)
            it.write("\nexit\n")
        }
        // The scripts print little, so the pipe cannot fill up while waiting
        if (!process.waitFor(TIMEOUT_S, TimeUnit.SECONDS)) {
            process.destroy()
            ShellResult(-1, "su did not answer")
        } else {
            ShellResult(process.exitValue(), process.inputStream.bufferedReader().readText())
        }
    } catch (e: Exception) {
        // No su binary: not rooted
        ShellResult(-1, e.message ?: "su is not available")
    }
}

// Commands with shell rights through Shizuku, which the user starts with wireless debugging or root
object ShizukuShell {
    private const val PERMISSION_REQUEST = 7401
    private const val BIND_TIMEOUT_MS = 10_000L

    enum class Status { NOT_RUNNING, NO_PERMISSION, READY }

    private val _status = MutableStateFlow(Status.NOT_RUNNING)
    val status: StateFlow<Status> = _status.asStateFlow()

    private var onPermission: ((Boolean) -> Unit)? = null
    private val lock = Mutex()
    @Volatile private var service: IShellService? = null

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(BuildConfig.APPLICATION_ID, ShizukuShellService::class.java.name))
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    // Called once at app start; Shizuku hands over its binder whenever it (re)starts
    fun init(onReady: () -> Unit) {
        Shizuku.addBinderReceivedListenerSticky {
            refresh()
            if (_status.value == Status.READY) onReady()
        }
        Shizuku.addBinderDeadListener {
            service = null
            refresh()
        }
        Shizuku.addRequestPermissionResultListener { requestCode, result ->
            if (requestCode != PERMISSION_REQUEST) return@addRequestPermissionResultListener
            refresh()
            onPermission?.invoke(result == PackageManager.PERMISSION_GRANTED)
            onPermission = null
        }
        refresh()
    }

    fun refresh() {
        // Every call throws once Shizuku stops, which can happen between two of them
        _status.value = runCatching {
            when {
                !Shizuku.pingBinder() -> Status.NOT_RUNNING
                // Versions before 11 are years old and work differently
                Shizuku.isPreV11() -> Status.NOT_RUNNING
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> Status.NO_PERMISSION
                else -> Status.READY
            }
        }.getOrDefault(Status.NOT_RUNNING)
    }

    // Shows Shizuku's own dialog; the answer comes back on the main thread
    fun requestPermission(onResult: (Boolean) -> Unit) {
        refresh()
        when (_status.value) {
            Status.READY -> onResult(true)
            Status.NOT_RUNNING -> onResult(false)
            Status.NO_PERMISSION -> {
                onPermission = onResult
                runCatching { Shizuku.requestPermission(PERMISSION_REQUEST) }.onFailure {
                    onPermission = null
                    onResult(false)
                }
            }
        }
    }

    suspend fun run(command: String): ShellResult {
        refresh()
        if (_status.value != Status.READY) return ShellResult(-1, "Shizuku is not running")
        val shell = obtain() ?: return ShellResult(-1, "Shizuku did not start the shell")
        return try {
            val raw = shell.run(command).orEmpty()
            ShellResult(raw.substringBefore('\n').toIntOrNull() ?: -1, raw.substringAfter('\n', ""))
        } catch (e: Exception) {
            service = null
            ShellResult(-1, e.message ?: "Shizuku shell failed")
        }
    }

    private suspend fun obtain(): IShellService? = lock.withLock {
        service?.takeIf { runCatching { it.asBinder().pingBinder() }.getOrDefault(false) }?.let { return it }
        withTimeoutOrNull(BIND_TIMEOUT_MS) {
            suspendCancellableCoroutine<IShellService?> { continuation ->
                val connection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                        val bound = binder?.takeIf { it.pingBinder() }?.let { IShellService.Stub.asInterface(it) }
                        service = bound
                        if (continuation.isActive) continuation.resume(bound)
                    }

                    override fun onServiceDisconnected(name: ComponentName?) {
                        service = null
                    }
                }
                try {
                    Shizuku.bindUserService(args, connection)
                } catch (e: Exception) {
                    Log.w(TAG, "Cannot bind the Shizuku shell", e)
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
    }
}

// Lives in the process Shizuku starts with shell rights, not in the app. Shizuku creates it
// through the no-argument constructor, so R8 keeps it (proguard-rules.pro).
class ShizukuShellService : IShellService.Stub() {
    override fun destroy() {
        exitProcess(0)
    }

    override fun run(command: String?): String = try {
        val process = ProcessBuilder("sh", "-c", command.orEmpty()).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        "${process.waitFor()}\n$output"
    } catch (e: Exception) {
        "-1\n${e.message}"
    }
}
