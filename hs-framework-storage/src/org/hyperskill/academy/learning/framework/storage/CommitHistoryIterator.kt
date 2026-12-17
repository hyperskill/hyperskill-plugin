package org.hyperskill.academy.learning.framework.storage

import java.util.PriorityQueue

/**
 * A commit and its hash, as [CommitHistoryIterator] returns them.
 */
data class HistoryEntry(val hash: String, val commit: FileBasedFrameworkStorage.Commit)

/**
 * Walks every commit reachable from [startHash] through parent links, newest first.
 *
 * The walk keeps a priority queue of the commits found so far and always takes the one with the latest timestamp,
 * like `git log`. So it has no depth limit, returns every commit once, and follows both parents of a merge
 * however long either side is. Of two commits with the same timestamp, the one found first comes first,
 * so a chain of commits saved within one millisecond still comes out child before parent.
 *
 * Commits are read lazily: taking the first n entries reads about n commits, not the whole history.
 * A commit that [loadCommit] cannot read is skipped together with the ancestors reachable only through it.
 */
class CommitHistoryIterator(
  startHash: String,
  private val loadCommit: (String) -> FileBasedFrameworkStorage.Commit?
) : Iterator<HistoryEntry> {

  private class Queued(val entry: HistoryEntry, val order: Long)

  private val queue = PriorityQueue(
    compareByDescending<Queued> { it.entry.commit.timestamp }.thenBy { it.order }
  )
  private val found = HashSet<String>()
  private var foundCount = 0L

  init {
    enqueue(startHash)
  }

  override fun hasNext(): Boolean = queue.isNotEmpty()

  override fun next(): HistoryEntry {
    val queued = queue.poll() ?: throw NoSuchElementException()
    for (parentHash in queued.entry.commit.parentHashes) {
      enqueue(parentHash)
    }
    return queued.entry
  }

  private fun enqueue(hash: String) {
    if (!found.add(hash)) return
    val commit = loadCommit(hash) ?: return
    queue.add(Queued(HistoryEntry(hash, commit), foundCount++))
  }
}
