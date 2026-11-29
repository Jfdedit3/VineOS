package com.hexadecinull.vineos.domain

import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal object QemuDisks {
    private val required = listOf("vda.qcow2", "vdb.qcow2", "efi_vars.fd")

    suspend fun prepare(archive: File, directory: File) {
        ZipFile(archive).use { zip ->
            val entries = required.associateWith { name ->
                val matches = zip.entries().asSequence().filter { it.name.endsWith("/Data/$name") && !it.isDirectory }.toList()
                require(matches.size == 1 && matches[0].size > 0) { "Missing or invalid QEMU disk: $name" }
                matches[0]
            }
            require(entries.values.sumOf { it.size } < directory.usableSpace) { "Not enough space to extract the VM" }
            for ((name, entry) in entries) {
                val destination = File(directory, name)
                val part = File(directory, "$name.part")
                try {
                    zip.getInputStream(entry).use { input ->
                        part.outputStream().buffered().use { output ->
                            val buffer = ByteArray(1024 * 1024)
                            var total = 0L
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                check(total <= entry.size) { "Invalid disk size" }
                                output.write(buffer, 0, count)
                            }
                            check(total == entry.size) { "Incomplete disk" }
                        }
                    }
                    check(!destination.exists() && part.renameTo(destination)) { "Could not save $name" }
                } finally {
                    part.delete()
                }
            }
        }
    }
}
