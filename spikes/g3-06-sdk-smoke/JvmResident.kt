// Own process RSS only; macOS ps prints KiB, no process inventory.
fun residentBytes(): Long {
    val p = ProcessBuilder("/bin/ps", "-o", "rss=", "-p", ProcessHandle.current().pid().toString()).start()
    val value = p.inputStream.bufferedReader().use { it.readText().trim().toLong() }
    check(p.waitFor() == 0 && value > 0)
    return value * 1024
}
