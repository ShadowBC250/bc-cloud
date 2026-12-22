package com.drdisagree.teledrive.desktop.vdrive

import com.drdisagree.teledrive.core.common.SafeLog
import com.drdisagree.teledrive.core.files.AppStoragePaths
import com.drdisagree.teledrive.core.media.MediaSourceFactory
import com.drdisagree.teledrive.core.transfer.StreamTransferTracker
import com.drdisagree.teledrive.core.transfer.StreamingImporter
import com.drdisagree.teledrive.core.telegram.TelegramAuthState
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.domain.repository.FileRepository
import com.drdisagree.teledrive.domain.repository.SettingsRepository
import com.drdisagree.teledrive.domain.repository.TelegramAuthRepository
import com.drdisagree.teledrive.domain.repository.TransferRepository
import com.drdisagree.teledrive.domain.repository.TrashRepository
import com.sun.jna.Platform
import java.io.File
import java.nio.file.Path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import org.cryptomator.jfuse.api.Fuse

/**
 * Mounts the drive as T: on Windows (through WinFsp) or ~/TeleDrive on Linux (through FUSE)
 * while the account is signed in, and unmounts it when the app exits or signs out.
 */
class VirtualDriveManager(
    private val fileRepository: FileRepository,
    private val transferRepository: TransferRepository,
    private val trashRepository: TrashRepository,
    private val mediaSourceFactory: MediaSourceFactory,
    private val settingsRepository: SettingsRepository,
    private val authRepository: TelegramAuthRepository,
    private val storagePaths: AppStoragePaths,
    private val telegramClient: TelegramClient,
    private val streamingImporter: StreamingImporter? = null,
    private val transferTracker: StreamTransferTracker? = null
) {

    @Volatile
    var mountPoint: Path? = null
        private set

    private var fuse: Fuse? = null

    /** True while the drive is mounted. */
    val isMounted: Boolean @Synchronized get() = fuse != null

    @Volatile
    private var fileSystem: VirtualDriveFileSystem? = null

    fun start(scope: CoroutineScope) {
        Runtime.getRuntime().addShutdownHook(Thread(::unmount, "vdrive-unmount"))
        combine(
            settingsRepository.preferences.map { it.onboardingComplete },
            authRepository.authState.map { it is TelegramAuthState.Ready }
        ) { onboarded, ready -> onboarded && ready }
            .distinctUntilChanged()
            .onEach { signedIn -> if (signedIn) mount() else unmount() }
            .launchIn(scope)
        scope.launch { trimCacheLoop() }
    }

    /**
     * Files read through the drive stay in TDLib's download cache, which nothing else trims: a
     * 5 GB copy off T: left 5 GB behind. Keep that cache within the "Max cache size" setting,
     * trimming only while no drive file is streaming.
     */
    private suspend fun trimCacheLoop() {
        while (true) {
            delay(CACHE_TRIM_INTERVAL_MS)
            val fs = fileSystem ?: continue
            if (fs.hasRemoteReads()) continue
            val limitMb = settingsRepository.preferences.first().maxCacheSizeMb
            if (limitMb <= 0) continue
            runCatching { telegramClient.trimDownloadedFiles(limitMb * 1024L * 1024L) }
                .onFailure { SafeLog.w(TAG, "cache trim failed: ${it.message}") }
        }
    }

    @Synchronized
    fun mount() {
        if (fuse != null) return
        if (Platform.isWindows() && !File(WINFSP_DLL).isFile) {
            SafeLog.w(TAG, "WinFsp is not installed; skipping the virtual drive")
            return
        }
        val target = targetMountPoint() ?: return
        try {
            val builder = Fuse.builder()
            val fileSystem = VirtualDriveFileSystem(
                errno = builder.errno(),
                fileRepository = fileRepository,
                transferRepository = transferRepository,
                trashRepository = trashRepository,
                mediaSourceFactory = mediaSourceFactory,
                stagingDir = File(storagePaths.filesDir, IMPORT_DIR),
                scratchDir = File(storagePaths.cacheDir, SCRATCH_DIR),
                streamingImporter = streamingImporter,
                transferTracker = transferTracker
            )
            val mounted = builder.build(fileSystem)
            try {
                mounted.mount(PROGRAM_NAME, target, *mountFlags())
            } catch (e: Exception) {
                runCatching { mounted.close() }
                throw e
            }
            fuse = mounted
            this.fileSystem = fileSystem
            mountPoint = target
            SafeLog.d(TAG, "virtual drive mounted at $target")
        } catch (e: Throwable) {
            SafeLog.e(TAG, "could not mount the virtual drive at $target", e)
        }
    }

    @Synchronized
    fun unmount() {
        val mounted = fuse ?: return
        fuse = null
        fileSystem = null
        mountPoint = null
        runCatching { mounted.close() }
            .onSuccess { SafeLog.d(TAG, "virtual drive unmounted") }
            .onFailure { SafeLog.w(TAG, "unmount failed", it) }
    }

    private fun targetMountPoint(): Path? =
        if (Platform.isWindows()) {
            val root = File("$DRIVE_LETTER:\\")
            if (root.exists()) {
                SafeLog.w(TAG, "drive $DRIVE_LETTER: is already in use; skipping the virtual drive")
                null
            } else {
                Path.of("$DRIVE_LETTER:\\")
            }
        } else {
            val dir = File(System.getProperty("user.home"), LINUX_MOUNT_DIR)
            dir.mkdirs()
            if (dir.list()?.isNotEmpty() == true) {
                SafeLog.w(TAG, "$dir is not empty; skipping the virtual drive")
                null
            } else {
                dir.toPath()
            }
        }

    private fun mountFlags(): Array<String> =
        if (Platform.isWindows()) {
            arrayOf(
                "-ouid=-1",
                "-ogid=-1",
                "-ovolname=$VOLUME_LABEL",
                "-oFileSystemName=$VOLUME_NAME"
            )
        } else {
            arrayOf("-ofsname=teledrive", "-osubtype=teledrive")
        }

    private companion object {
        const val TAG = "VirtualDrive"
        const val PROGRAM_NAME = "teledrive"
        const val VOLUME_NAME = "TeleDrive"

        /** What Explorer shows next to T:. A label only: the file system name stays. */
        const val VOLUME_LABEL = "BC Cloud"
        const val DRIVE_LETTER = "T"
        const val LINUX_MOUNT_DIR = "TeleDrive"
        const val IMPORT_DIR = "imports"
        const val SCRATCH_DIR = "vdrive"
        const val CACHE_TRIM_INTERVAL_MS = 60_000L
        const val WINFSP_DLL = "C:\\Program Files (x86)\\WinFsp\\bin\\winfsp-x64.dll"
    }
}
