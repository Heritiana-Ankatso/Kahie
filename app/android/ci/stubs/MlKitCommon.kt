package com.google.mlkit.common.model

import com.google.android.gms.tasks.Task

abstract class RemoteModel

class DownloadConditions {
    class Builder { fun build() = DownloadConditions() }
}

abstract class RemoteModelManager {
    abstract fun isModelDownloaded(m: RemoteModel): Task<Boolean>
    abstract fun download(m: RemoteModel, c: DownloadConditions): Task<Void?>
    companion object { fun getInstance(): RemoteModelManager = TODO() }
}
