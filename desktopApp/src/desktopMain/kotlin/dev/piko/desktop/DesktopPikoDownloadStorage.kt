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

        /** 目标盘与缓存盘不同时，把临时缓存放到目标目录下的 .piko-cache，避免先写 C 盘再跨盘复制。 */
    private fun effectiveCacheDirectory(): File {
        val target = directory
        val cacheRoot = cacheDirectory.toPath().toAbsolutePath().normalize().root
        val targetRoot = target.toPath().toAbsolutePath().normalize().root
        val sameVolume = cacheRoot != null &&
            targetRoot != null &&
            cacheRoot.toString().equals(targetRoot.toString(), ignoreCase = true)
        return if (sameVolume) cacheDirectory else File(target, ".piko-cache")
    }
    
    override suspend fun cacheTarget(name: String): String = withContext(Dispatchers.IO) {
        val effectiveCache = effectiveCacheDirectory()
        val legacyDirs = listOfNotNull(
            legacyCacheDirectory,
            cacheDirectory.takeIf {
                it.toPath().toAbsolutePath().normalize() !=
                    effectiveCache.toPath().toAbsolutePath().normalize()
            },
        )

        // Windows 统一使用顺序追加块包（.pack），macOS 与 Linux 继续使用稀疏文件（.data）。
        if (usePackCache) {
            val primary = effectiveCache.resolve("$name.pack")
            if (!primary.exists()) {
                for (dir in legacyDirs) {
                    val legacyPack = dir.resolve("$name.pack")
                    if (legacyPack.isFile) {
                        return@withContext legacyPack.absolutePath
                    }
                }
            }
            if (!effectiveCache.isDirectory) effectiveCache.mkdirs()
            return@withContext primary.absolutePath
        }

        val primary = effectiveCache.resolve("$name.data")
        if (!primary.exists() && !File("${primary.path}.blocks").exists()) {
            for (dir in legacyDirs) {
                val legacy = dir.resolve("$name.data")
                if (legacy.isFile || File("${legacy.path}.blocks").isFile) {
                    return@withContext legacy.absolutePath
                }
            }
        }
        if (!effectiveCache.isDirectory) effectiveCache.mkdirs()
        primary.absolutePath
    }
    
    private val directory: File get() = directoryProvider()

    override fun forDirectory(directory: String?): PikoDownloadStorage {
        val normalized = directory?.trim()?.takeIf { it.isNotEmpty() } ?: return this
        val target = File(normalized)
        return DesktopPikoDownloadStorage(
            cacheDirectory = cacheDirectory,
            legacyCacheDirectory = legacyCacheDirectory,
            usePackCache = usePackCache,
            directoryProvider = { target },
        )
    }

    // File.resolve 在 Windows 上也认 / 分隔的相对路径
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
        // 自底向上：子文件夹先删空，上级才删得掉
        if (root.isDirectory) root.walkBottomUp().filter { it.isDirectory }.forEach { it.delete() }
    }
}
