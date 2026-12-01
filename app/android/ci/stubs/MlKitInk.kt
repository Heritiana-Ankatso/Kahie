package com.google.mlkit.vision.digitalink

import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.RemoteModel

class DigitalInkRecognitionModelIdentifier {
    companion object { fun fromLanguageTag(tag: String): DigitalInkRecognitionModelIdentifier? = null }
}

class DigitalInkRecognitionModel : RemoteModel() {
    class Builder { fun build() = DigitalInkRecognitionModel() }
    companion object { fun builder(id: DigitalInkRecognitionModelIdentifier) = Builder() }
}

class DigitalInkRecognizerOptions {
    class Builder { fun build() = DigitalInkRecognizerOptions() }
    companion object { fun builder(m: DigitalInkRecognitionModel) = Builder() }
}

class Ink {
    class Point { companion object { fun create(x: Float, y: Float, t: Long): Point = Point() } }
    class Stroke {
        class Builder { fun addPoint(p: Point): Builder = this; fun build() = Stroke() }
        companion object { fun builder() = Builder() }
    }
    class Builder { fun addStroke(s: Stroke): Builder = this; fun build() = Ink() }
    companion object { fun builder() = Builder() }
}

class WritingArea(w: Float, h: Float)

class RecognitionContext {
    class Builder { fun setPreContext(c: String): Builder = this; fun setWritingArea(a: WritingArea): Builder = this; fun build() = RecognitionContext() }
    companion object { fun builder() = Builder() }
}

class RecognitionCandidate { val text: String = "" }
class RecognitionResult { val candidates: List<RecognitionCandidate> = emptyList() }

interface DigitalInkRecognizer {
    fun recognize(ink: Ink, ctx: RecognitionContext): Task<RecognitionResult>
    fun close()
}

object DigitalInkRecognition {
    fun getClient(o: DigitalInkRecognizerOptions): DigitalInkRecognizer = TODO()
}
