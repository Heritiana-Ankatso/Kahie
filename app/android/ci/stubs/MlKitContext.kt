package com.google.mlkit.common.sdkinternal

import android.content.Context

class MlKitContext {
    companion object { fun initializeIfNeeded(ctx: Context): MlKitContext = MlKitContext() }
}
