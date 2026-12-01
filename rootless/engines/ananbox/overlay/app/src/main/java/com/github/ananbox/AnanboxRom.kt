package com.github.ananbox
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.File
import java.io.IOException
import java.net.URL
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Paths
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

object AnanboxRom {
    const val URL_STRING="https://github.com/Ananbox/ananbox/releases/download/v0.0.2/rootfs_arm64.7z"
    const val SHA256="31c7976b6b3b6f6df1028b8dde67fffc2d7b3b7a1abb5f948de3d6517860fe4b"
    const val SIZE=189561958L
    private const val LIMIT=8L*1024*1024*1024
    fun install(base: File,report: (String)->Unit) {
        val root=File(base,"rootfs")
        if(File(root,"run.sh").isFile&&runCatching { File(base,"rom-version").readText() }.getOrNull()==SHA256) return
        if(root.exists()) throw IOException("Existing unverified Ananbox guest; refusing overwrite")
        val archive=File(base,"rom.7z.part")
        val stage=Files.createTempDirectory(base.toPath(),"stage-").toFile()
        try {
            val conn=URL(URL_STRING).openConnection() as HttpsURLConnection
            conn.connectTimeout=20000; conn.readTimeout=60000
            try {
                val digest=MessageDigest.getInstance("SHA-256")
                var total=0L
                conn.inputStream.buffered().use { input ->
                    archive.outputStream().buffered().use { out ->
                        val b=ByteArray(128*1024)
                        var last=-1
                        while(true) {
                            val n=input.read(b); if(n<0) break
                            total+=n
                            if(total>SIZE) throw IOException("ROM larger than expected")
                            digest.update(b,0,n); out.write(b,0,n)
                            val percent=(100*total/SIZE).toInt()
                            if(percent!=last) { report("Downloading Ananbox ROM: "+percent+"%"); last=percent }
                        }
                    }
                }
                val actual=digest.digest().joinToString("") { "%02x".format(it) }
                if(total!=SIZE||actual!=SHA256) throw IOException("Official ROM checksum mismatch")
            } finally { conn.disconnect() }
            report("Extracting verified ROM")
            data class Link(val path: File,val target: String)
            val links=mutableListOf<Link>()
            val dirs=mutableListOf<Pair<File,Int>>()
            val seen=hashSetOf<String>()
            var expanded=0L
            SevenZFile(archive).use { seven ->
                while(true) {
                    val e=seven.nextEntry?:break
                    val name=e.name.trimEnd('/')
                    val components=name.split('/')
                    if(components.firstOrNull()!="rootfs"||components.any { it.isEmpty()||it=="."||it==".."||'\\' in it }||
                        !seen.add(name)) throw IOException("Unexpected ROM entry: "+name)
                    val path=File(stage,name)
                    if(!path.canonicalPath.startsWith(stage.canonicalPath+"/")) throw IOException("ROM path outside staging")
                    val mode=if(e.hasWindowsAttributes) e.windowsAttributes ushr 16 else 0
                    val kind=mode and 0xF000
                    if(e.isDirectory) {
                        if(!path.isDirectory&&!path.mkdirs()) throw IOException("Create directory: "+name)
                        dirs+=path to mode
                        continue
                    }
                    val parent=path.parentFile?:throw IOException("Missing parent")
                    if(!parent.isDirectory&&!parent.mkdirs()) throw IOException("Create parent: "+name)
                    if(e.size<0||e.size>LIMIT-expanded) throw IOException("ROM extraction limit")
                    expanded+=e.size
                    if(kind==0xA000) {
                        if(e.size !in 1L..4096L) throw IOException("Invalid symbolic link")
                        val bytes=ByteArray(e.size.toInt())
                        var at=0
                        while(at<bytes.size) {
                            val n=seven.read(bytes,at,bytes.size-at)
                            if(n<=0) throw IOException("Truncated symbolic link")
                            at+=n
                        }
                        val target=bytes.toString(Charsets.UTF_8)
                        if(target.isBlank()||'\u0000' in target) throw IOException("Invalid link target")
                        links+=Link(path,target)
                    } else {
                        if(kind!=0&&kind!=0x8000) throw IOException("Unsupported special entry: "+name)
                        if(!path.createNewFile()) throw IOException("Duplicate file: "+name)
                        path.outputStream().buffered().use { out ->
                            val buf=ByteArray(128*1024); var remain=e.size
                            while(remain>0) {
                                val n=seven.read(buf,0,minOf(buf.size.toLong(),remain).toInt())
                                if(n<=0) throw IOException("Truncated ROM: "+name)
                                out.write(buf,0,n); remain-=n
                            }
                        }
                        android.system.Os.chmod(path.path,if(mode==0) 0x1C0 else (mode and 0x1FF) or 0x180)
                    }
                }
            }
            for(link in links) {
                if(Files.exists(link.path.toPath(),NOFOLLOW_LINKS)) throw IOException("Conflicting link")
                Files.createSymbolicLink(link.path.toPath(),Paths.get(link.target))
            }
            for((dir,mode) in dirs.asReversed()) android.system.Os.chmod(dir.path,(mode and 0x1FF) or 0x1C0)
            val staged=File(stage,"rootfs")
            if(!Files.isRegularFile(File(staged,"run.sh").toPath(),NOFOLLOW_LINKS)) throw IOException("ROM missing run.sh")
            val launcher=File(staged,"run.sh").readText()
            if(launcher.contains("/data/data/com.github.ananbox")||launcher.contains("/data/user/0/com.github.ananbox"))
                throw IOException("ROM launcher needs package-path port")
            if(!staged.renameTo(root)) throw IOException("Could not commit ROM")
            File(base,"rom-version").writeText(SHA256)
        } finally {
            archive.delete()
            runCatching { Files.walk(stage.toPath()).use { it.sorted(Comparator.reverseOrder()).forEach { path -> Files.deleteIfExists(path) } } }
        }
    }
}
