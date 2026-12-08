package io.github.shtaigen.reshima.list;

/**
 * The caller's choice when the item may be a duplicate (BR-06, ADR-009). Without a choice a duplicate is 409
 * {@code DUPLICATE}. Raising the duplicate's quantity is the delta endpoint (step 1e-2), not a value here.
 */
public enum OnDuplicate {
    /** Insert the item whether or not a duplicate exists. */
    ADD_SEPARATE
}
