package mobi.beyondpod.revival.service

import kotlinx.coroutines.flow.MutableStateFlow

/** Why a download the user asked for could not start. Written by the download repository, shown by AppShell. */
object DownloadErrors {
    val message = MutableStateFlow<String?>(null)
}
