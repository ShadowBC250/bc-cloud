package com.drdisagree.teledrive.desktop.vdrive

import com.drdisagree.teledrive.core.common.AppResult
import com.drdisagree.teledrive.core.crypto.StreamCrypto
import com.drdisagree.teledrive.core.crypto.WrappedKeyRepository
import com.drdisagree.teledrive.core.media.MediaSourceFactory
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.data.local.dao.FilePartDao
import com.drdisagree.teledrive.domain.model.BackupState
import com.drdisagree.teledrive.domain.model.DriveFile
import com.drdisagree.teledrive.domain.model.DriveFolder
import com.drdisagree.teledrive.domain.model.FileCategory
import com.drdisagree.teledrive.domain.repository.FileRepository
import com.drdisagree.teledrive.domain.repository.TransferRepository
import com.drdisagree.teledrive.domain.repository.TrashRepository
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.flowOf
import org.cryptomator.jfuse.api.Fuse

/**
 * Mounts [VirtualDriveFileSystem] over in-memory fake repositories, with no Telegram account.
 * Imported files are copied to `<root>/store` and logged in `<root>/index.log`, so a test can
 * check what the "cloud" received. Run by [VirtualDriveLinuxFuseTest] in a child process.
 *
 * Arguments: root mountpoint importDelayMs (negative = the import never finishes).
 */
object FuseHarness {

    private val folders = ConcurrentHashMap<String, DriveFolder>()
    private val files = ConcurrentHashMap<String, DriveFile>()

    @JvmStatic
    fun main(args: Array<String>) {
        val root = File(args[0])
        val mountPoint = Path.of(args[1])
        val importDelayMs = args[2].toLong()
        val store = File(root, "store").apply { mkdirs() }
        val log = File(root, "index.log")
        val builder = Fuse.builder()
        val fs = VirtualDriveFileSystem(
            errno = builder.errno(),
            fileRepository = fileRepository(store, log, importDelayMs),
            transferRepository = fake { name, _ ->
                when (name) {
                    "enqueueUpload" -> AppResult.Success("job")
                    "cancelForFiles" -> Unit
                    else -> throw UnsupportedOperationException(name)
                }
            },
            trashRepository = fake { name, a ->
                when (name) {
                    "moveFilesToTrash" -> {
                        (a[0] as List<*>).forEach { files.remove(it as String) }
                        AppResult.Success(Unit)
                    }

                    "moveFolderToTrash" -> {
                        folders.remove(a[0] as String)
                        AppResult.Success(Unit)
                    }

                    else -> throw UnsupportedOperationException(name)
                }
            },
            mediaSourceFactory = MediaSourceFactory(
                unused<TelegramClient>(), StreamCrypto(), unused<WrappedKeyRepository>(), unused<FilePartDao>()
            ),
            stagingDir = File(root, "imports"),
            scratchDir = File(root, "scratch")
        )
        val mounted = builder.build(fs)
        Runtime.getRuntime().addShutdownHook(Thread { runCatching { mounted.close() } })
        mounted.mount("teledrive", mountPoint, "-ofsname=teledrive", "-osubtype=teledrive")
        println("READY")
        System.out.flush()
        // The parent closes our stdin to ask for a clean unmount.
        while (System.`in`.read() >= 0) Unit
        mounted.close()
    }

    private fun now() = System.currentTimeMillis()

    private fun fileRepository(store: File, log: File, importDelayMs: Long): FileRepository = fake { name, a ->
        when (name) {
            "observeFolders" -> flowOf(folders.values.filter { it.parentId == a[0] as String? }.sortedBy { it.name })
            "observeFiles" -> {
                val spec = a[0] as com.drdisagree.teledrive.domain.model.FileQuerySpec
                flowOf(files.values.filter { it.folderId == spec.folderId }.sortedBy { it.name })
            }

            "getFile" -> files[a[0] as String]
            "getFolder" -> folders[a[0] as String]
            "createFolder" -> {
                val f = DriveFolder(UUID.randomUUID().toString(), a[0] as String?, a[1] as String, false, false, false, false, null, now(), now())
                folders[f.id] = f
                AppResult.Success(f)
            }

            "renameFile" -> {
                files.computeIfPresent(a[0] as String) { _, f -> f.copy(name = a[1] as String) }
                AppResult.Success(Unit)
            }

            "renameFolder" -> {
                folders.computeIfPresent(a[0] as String) { _, f -> f.copy(name = a[1] as String) }
                AppResult.Success(Unit)
            }

            "moveFiles" -> {
                (a[0] as List<*>).forEach { id ->
                    files.computeIfPresent(id as String) { _, f -> f.copy(folderId = a[1] as String?) }
                }
                AppResult.Success(Unit)
            }

            "moveFolder" -> {
                folders.computeIfPresent(a[0] as String) { _, f -> f.copy(parentId = a[1] as String?) }
                AppResult.Success(Unit)
            }

            "fileIdsNamed" -> files.values.filter { it.folderId == a[0] as String? && it.name == a[1] }.map { it.id }
            "folderNamesIn" -> folders.values.filter { it.parentId == a[0] as String? }.map { it.name }
            "importLocalFile" -> {
                if (importDelayMs < 0) Thread.sleep(Long.MAX_VALUE) else Thread.sleep(importDelayMs)
                val src = File(a[0] as String)
                val id = UUID.randomUUID().toString()
                val dest = File(store, id)
                Files.copy(src.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
                val displayName = (a[2] as String?) ?: src.name
                val f = DriveFile(
                    id, a[1] as String?, displayName, dest.length(), "application/octet-stream",
                    FileCategory.OTHER, dest.absolutePath, null, null, null, null, null,
                    BackupState.NONE, false, false, false, false, false, null, null, null, null,
                    createdAt = now(), modifiedAt = now(), addedAt = now()
                )
                files[id] = f
                synchronized(log) { log.appendText("$id\t${f.folderId ?: "-"}\t$displayName\t${f.sizeBytes}\n") }
                AppResult.Success(f)
            }

            else -> throw UnsupportedOperationException(name)
        }
    }

    private inline fun <reified T : Any> fake(crossinline handler: (String, List<Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, args ->
            handler(m.name, args?.toList().orEmpty())
        } as T

    private inline fun <reified T : Any> unused(): T = Proxy.newProxyInstance(
        T::class.java.classLoader, arrayOf(T::class.java)
    ) { _, m, _ -> throw UnsupportedOperationException(m.name) } as T
}
