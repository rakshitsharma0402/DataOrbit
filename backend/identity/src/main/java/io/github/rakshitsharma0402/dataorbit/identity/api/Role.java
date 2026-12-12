package io.github.rakshitsharma0402.dataorbit.identity.api;

/**
 * A workspace role (book section 6.3). A role is a named set of permissions; services check the
 * permission, never the role.
 */
public enum Role {
    ADMINISTRATOR,
    MEMBER,
    VIEWER
}
