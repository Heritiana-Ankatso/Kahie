// Compile-time stubs for kt-check.sh only: ML Kit is on Google Maven, which the check cannot reach.
package com.google.android.gms.tasks

abstract class Task<T> {
    abstract fun addOnSuccessListener(l: (T) -> Unit): Task<T>
    abstract fun addOnFailureListener(l: (Exception) -> Unit): Task<T>
}
