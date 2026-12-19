package dev.piko.desktop

import dev.piko.shared.PikoHome
import dev.piko.shared.download.PikoDownloadStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 下载目录每次现取：设置页改了位置之后，新任务直接落到新目录，不必重建下载调度器。 */
class DesktopPikoDownloadStorage(
    private val cacheDirectory: File = PikoHome.downloadCacheRoot.toFile(),
    private val legacyCacheDirectory: File? = PikoHome.root.resolve("download-cache").toFile()
        .takeIf { it.toPath().toAbsolutePath().normalize() != cacheDirectory.toPath().toAbsolutePath().normalize() },
    private val usePackCache: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true),
    private val directoryProvider: () -> File,
    /** 任务专属目录：缓存直接放目标目录；根 storage 仍用默认缓存目录给播放等使用。 */
    private val cacheInTargetDirectory: Boolean = false,
) : PikoDownloadStorage {
    constructor(
        cacheDirectory: File,
        directoryProvider: () -> File,
    ) : this(
        cacheDirectory = cacheDirectory,
        legacyCacheDirectory = null,
        usePackCache = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true),
        directoryProvider = directoryProvider,
    )

    private val directory: File get() = directoryProvider()

    override suspend fun cacheTarget(name: String): String = withContext(Dispatchers.IO) {
        val suffix = if (usePackCache) ".pack" else ".data"

        // 任务专属目录：缓存文件直接放 E:\AAA 根下，不建 .piko-cache
        if (cacheInTargetDirectory) {
            val targetDir = directory
            if (!targetDir.isDirectory) targetDir.mkdirs()
            return@withContext targetDir.resolve("$name$suffix").absolutePath
        }

        // 根 storage 仍保持原来的默认缓存行为（播放缓存等）
        val primary = cacheDirectory.resolve("$name$suffix")
        if (!primary.exists()) {
            val legacyPack = legacyCacheDirectory?.resolve("$name$suffix")
            if (legacyPack != null && legacyPack.isFile) {
                return@withContext legacyPack.absolutePath
            }
        }
        if (!cacheDirectory.isDirectory) cacheDirectory.mkdirs()
        primary.absolutePath
    }

    override fun forDirectory(directory: String?): PikoDownloadStorage {
        val normalized = directory?.trim()?.takeIf { it.isNotEmpty() } ?: return this
        val target = File(normalized)
        return DesktopPikoDownloadStorage(
            cacheDirectory = cacheDirectory,
            legacyCacheDirectory = legacyCacheDirectory,
            usePackCache = usePackCache,
            directoryProvider = { target },
            cacheInTargetDirectory = true,
        )
    }

    override fun pathFor(fileName: String): String = directory.resolve(fileName).absolutePath

    override suspend fun downloadTarget(fileName: String): String = withContext(Dispatchers.IO) {
        val target = directory.resolve(fileName)
        target.parentFile?.let { parent -> if (!parent.isDirectory) parent.mkdirs() }
        target.absolutePath
    }

    override suspend fun commit(fileName: String, downloadedPath: String): String = downloadedPath

    override suspend fun existingLength(fileName: String): Long = withContext(Dispatchers.IO) {
        directory.resolve(fileName).takeIf { it.isFile }?.length() ?: 0L
    }

    override suspend fun exists(fileName: String): Boolean = withContext(Dispatchers.IO) {
        directory.resolve(fileName).exists()
    }

    override suspend fun delete(path: String): Boolean = withContext(Dispatchers.IO) {
        File(path).takeIf { it.isAbsolute }?.delete() == true || directory.resolve(path).delete()
    }

    override suspend fun locate(fileName: String): String? = withContext(Dispatchers.IO) {
        directory.resolve(fileName).takeIf { it.exists() }?.absolutePath
    }

    override suspend fun pruneEmptyFolders(folder: String) = withContext(Dispatchers.IO) {
        val root = directory.resolve(folder)
        if (root.isDirectory) root.walkBottomUp().filter { it.isDirectory }.forEach { it.delete() }
    }
}
