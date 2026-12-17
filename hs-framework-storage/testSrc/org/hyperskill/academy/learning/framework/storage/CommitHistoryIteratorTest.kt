package org.hyperskill.academy.learning.framework.storage

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path

class CommitHistoryIteratorTest {
  private lateinit var storageDir: Path
  private lateinit var storage: FileBasedFrameworkStorage

  @Before
  fun setUp() {
    storageDir = Files.createTempDirectory("commit-history-test")
    storage = FileBasedFrameworkStorage(storageDir)
  }

  @After
  fun tearDown() {
    if (::storage.isInitialized) {
      storage.close()
    }
    if (::storageDir.isInitialized && Files.exists(storageDir)) {
      Files.walk(storageDir).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
    }
  }

  @Test
  fun `test history deeper than 20 commits`() {
    val savedCommits = (1..30).map { save("stage_1", "version $it") }

    val history = storage.getHistory(savedCommits.last()).asSequence().map { it.hash }.toList()

    assertEquals(savedCommits.reversed(), history)
  }

  @Test
  fun `test both sides of a merge with a long and a short side`() {
    val base = save("base", "base")
    val shortSide = (1..2).map { save("short", "short $it", parentRef = "base") }
    val longSide = (1..25).map { save("long", "long $it", parentRef = "base") }
    storage.saveMergeSnapshot("long", state("merged"), listOf("long", "short"), "Merge")
    val merge = storage.resolveRef("long")!!

    val history = storage.getHistory(merge).asSequence().toList()
    val hashes = history.map { it.hash }

    assertEquals(merge, hashes.first())
    assertEquals("every commit once", hashes.size, hashes.toSet().size)
    assertEquals((listOf(merge, base) + shortSide + longSide).toSet(), hashes.toSet())
    assertEquals(longSide.reversed(), hashes.filter { it in longSide })
    assertEquals(shortSide.reversed(), hashes.filter { it in shortSide })
    assertTrue(history.first().commit.parentHashes.size == 2)
  }

  @Test
  fun `test commits of both sides of a merge are ordered by timestamp`() {
    val commits = mapOf(
      "merge" to commit(100, "a3", "b1"),
      "a3" to commit(90, "a2"),
      "a2" to commit(80, "a1"),
      "a1" to commit(30, "base"),
      "b1" to commit(50, "base"),
      "base" to commit(10)
    )

    val history = CommitHistoryIterator("merge") { commits[it] }.asSequence().map { it.hash }.toList()

    assertEquals(listOf("merge", "a3", "a2", "b1", "a1", "base"), history)
  }

  @Test
  fun `test reads only the commits it returns and their parents`() {
    val commits = (1..100).associate { "c$it" to commit(it.toLong(), *(if (it > 1) arrayOf("c${it - 1}") else emptyArray())) }
    val read = mutableListOf<String>()

    val history = CommitHistoryIterator("c100") { hash -> read += hash; commits[hash] }
    val firstFive = (1..5).map { history.next().hash }

    assertEquals(listOf("c100", "c99", "c98", "c97", "c96"), firstFive)
    assertEquals(listOf("c100", "c99", "c98", "c97", "c96", "c95"), read)
    assertTrue(history.hasNext())
  }

  @Test
  fun `test commit that cannot be read is skipped`() {
    val commits = mapOf(
      "head" to commit(30, "missing", "side"),
      "side" to commit(20)
    )

    val history = CommitHistoryIterator("head") { commits[it] }

    assertEquals(listOf("head", "side"), history.asSequence().map { it.hash }.toList())
    assertFalse(history.hasNext())
  }

  private fun save(ref: String, content: String, parentRef: String? = null): String {
    storage.saveSnapshot(ref, state(content), parentRef)
    return storage.resolveRef(ref)!!
  }

  private fun state(content: String): Map<String, FileEntry> = mapOf("Main.kt" to FileEntry(content))

  private fun commit(timestamp: Long, vararg parents: String): FileBasedFrameworkStorage.Commit =
    FileBasedFrameworkStorage.Commit("snapshot", parents.toList(), timestamp)
}
