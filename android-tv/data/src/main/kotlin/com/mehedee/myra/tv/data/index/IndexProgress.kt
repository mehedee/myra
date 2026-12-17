package com.mehedee.myra.tv.data.index

enum class ScanState { QUEUED, SCANNING, DONE, FAILED }

data class SourceProgress(
  val sourceId: String,
  val state: ScanState,
  val folders: Int = 0,
  val unchangedFolders: Int = 0,
  val files: Int = 0,
  val failedFolders: Int = 0,
  val removed: Int = 0,
  val error: String? = null,
)

/** Keyed by source ID. Only sources scanned since the process started appear. */
data class IndexProgress(val sources: Map<String, SourceProgress> = emptyMap()) {
  val isRunning: Boolean
    get() = sources.values.any { it.state == ScanState.QUEUED || it.state == ScanState.SCANNING }
}
