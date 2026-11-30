package io.github.rakshitsharma0402.dataorbit.storage.api;

/** What inspection observed for one object (handbook chapter 10, ADR-0003). */
public enum ObjectCondition {
    /** A finalized object that could be read in full. */
    FINALIZED,
    /** An attempt-owned temporary {@code .part} object, recorded in the database or not. */
    TEMPORARY,
    /** An expected object that does not exist. */
    MISSING,
    /** An object that exists but could not be read in full. */
    UNREADABLE
}
