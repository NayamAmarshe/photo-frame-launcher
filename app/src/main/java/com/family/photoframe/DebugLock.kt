package com.family.photoframe

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * The lock on the /debug terminal.
 *
 *  - There is no default password. Until one is set ON THE PHOTO FRAME ITSELF, the terminal is off.
 *  - Only a salted, slow hash of the password is kept.
 *  - After 5 wrong tries, nobody can try again for a minute.
 *  - A correct password gives a random token, which every terminal request must carry.
 */
class DebugLock(private val store: Store, private val now: () -> Long = { System.currentTimeMillis() }) {

    interface Store {
        fun read(): String?
        fun write(value: String?)
    }

    class Login(val status: Int, val token: String?, val error: String?)

    private val random = SecureRandom()
    private val tokens = HashMap<String, Long>()   // token -> last time it was used
    private var fails = 0
    private var lockedUntil = 0L

    @Synchronized fun hasPassword(): Boolean = !store.read().isNullOrEmpty()

    /** Returns null when saved, or the reason it was not. */
    @Synchronized fun setPassword(password: String): String? {
        if (password.length < MIN_LENGTH) return "Use at least $MIN_LENGTH characters."
        if (password.length > MAX_LENGTH) return "That password is too long."
        val salt = ByteArray(16).also { random.nextBytes(it) }
        store.write(hex(salt) + ":" + hex(hash(password, salt)))
        forgetEverything()
        return null
    }

    @Synchronized fun removePassword() {
        store.write(null)
        forgetEverything()
    }

    @Synchronized fun login(password: String): Login {
        val saved = store.read()?.split(":")
        if (saved == null || saved.size != 2) return Login(403, null, "The terminal is off.")
        if (now() < lockedUntil) return Login(429, null, "Too many wrong tries. Wait a minute.")
        if (!MessageDigest.isEqual(hash(password, unhex(saved[0])), unhex(saved[1]))) {
            if (++fails >= MAX_FAILS) { fails = 0; lockedUntil = now() + LOCK_MS }
            return Login(401, null, "Wrong password.")
        }
        fails = 0
        if (tokens.size >= 8) tokens.clear()
        val token = hex(ByteArray(24).also { random.nextBytes(it) })
        tokens[token] = now()
        return Login(200, token, null)
    }

    /** Is this token still good? Using it keeps it alive. */
    @Synchronized fun allows(token: String?): Boolean {
        if (token == null || !hasPassword()) return false
        val used = tokens[token] ?: return false
        if (now() - used > IDLE_MS) { tokens.remove(token); return false }
        tokens[token] = now()
        return true
    }

    private fun forgetEverything() {
        tokens.clear()
        fails = 0
        lockedUntil = 0L
    }

    private fun hash(password: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")   // the newest one Android 6 has
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, 12_000, 160)).encoded

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    companion object {
        const val MIN_LENGTH = 8
        const val MAX_LENGTH = 100
        const val MAX_FAILS = 5
        const val LOCK_MS = 60_000L
        const val IDLE_MS = 60 * 60 * 1000L
    }
}
