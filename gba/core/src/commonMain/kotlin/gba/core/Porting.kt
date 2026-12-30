package gba.core

/**
 * Marks a test as verifying one or more ported decomp functions.
 *
 * Used by legacy `fe8.game.*` tests until their system is migrated (ADR 0017); tests of modern code
 * do not need it. It is not a progress measure: `tools/progress.py` only lists names that are
 * missing from `reference/decomp_functions.tsv`.
 *
 * Per `docs/decisions/0006-verification-policy.md`, a verifying test must compare against ground
 * truth that does not come from our own port: mGBA reference data (differential test) or values
 * derived from the ROM. A unit test that only re-states the Kotlin logic does not qualify.
 *
 * SOURCE retention: this is read by tooling only and costs nothing at runtime.
 *
 * @property functions decomp function names exactly as listed in the `name` column of
 *   `reference/decomp_functions.tsv`.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
public annotation class VerifiesPort(vararg val functions: String)
