package com.invox.tenant.entity;

public final class AuditAction {

    public static final String WORKSPACE_CREATED = "WORKSPACE_CREATED";
    public static final String WORKSPACE_UPDATED = "WORKSPACE_UPDATED";
    public static final String WORKSPACE_DELETED = "WORKSPACE_DELETED";
    public static final String CURRENCY_LOCKED = "CURRENCY_LOCKED";
    public static final String MEMBER_ROLE_CHANGED = "MEMBER_ROLE_CHANGED";
    public static final String MEMBER_SUSPENDED = "MEMBER_SUSPENDED";
    public static final String MEMBER_REACTIVATED = "MEMBER_REACTIVATED";
    public static final String MEMBER_REMOVED = "MEMBER_REMOVED";
    public static final String MEMBER_LEFT = "MEMBER_LEFT";
    public static final String OWNERSHIP_TRANSFERRED = "OWNERSHIP_TRANSFERRED";
    public static final String INVITE_CREATED = "INVITE_CREATED";
    public static final String INVITE_RESENT = "INVITE_RESENT";
    public static final String INVITE_REVOKED = "INVITE_REVOKED";
    public static final String INVITE_ACCEPTED = "INVITE_ACCEPTED";
    public static final String INVITE_DECLINED = "INVITE_DECLINED";
    public static final String TENANT_SUSPENDED = "TENANT_SUSPENDED";
    public static final String TENANT_REACTIVATED = "TENANT_REACTIVATED";

    private AuditAction() {
    }
}
