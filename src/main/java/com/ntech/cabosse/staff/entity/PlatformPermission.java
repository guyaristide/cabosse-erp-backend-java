package com.ntech.cabosse.staff.entity;

import com.ntech.cabosse.shared.i18n.Messages;

/**
 * Les droits d'un agent du back-office (SAAS-35, demandé le 16/11/2026).
 *
 * <p>Jusque-là, être agent ouvrait tout : un agent invité la veille
 * pouvait suspendre une structure ou restaurer une base. Ces droits sont
 * distincts de ceux des structures ({@code Permission}) : une structure
 * ne les voit jamais, et un agent ne les tient que dans le back-office.</p>
 *
 * <p>Chaque domaine a son droit de lecture et son droit d'agir ; les
 * gestes lourds (suspendre, licences, opérations techniques) ont le leur,
 * pour qu'on puisse confier la fiche d'une structure sans confier son
 * abonnement ni sa base.</p>
 */
public enum PlatformPermission {

    TENANTS_READ(Domain.TENANTS, "m.ppr-tenants-read"),
    TENANTS_MANAGE(Domain.TENANTS, "m.ppr-tenants-manage"),
    TENANTS_SUSPEND(Domain.TENANTS, "m.ppr-tenants-suspend"),
    TENANT_USERS_MANAGE(Domain.TENANTS, "m.ppr-tenant-users-manage"),
    LICENSES_MANAGE(Domain.LICENSES, "m.ppr-licenses-manage"),
    TECHNICAL_OPERATE(Domain.TECHNICAL, "m.ppr-technical-operate"),
    CRM_READ(Domain.CRM, "m.ppr-crm-read"),
    CRM_MANAGE(Domain.CRM, "m.ppr-crm-manage"),
    SUPPORT_READ(Domain.SUPPORT, "m.ppr-support-read"),
    SUPPORT_MANAGE(Domain.SUPPORT, "m.ppr-support-manage"),
    CATALOG_READ(Domain.CATALOG, "m.ppr-catalog-read"),
    CATALOG_MANAGE(Domain.CATALOG, "m.ppr-catalog-manage"),
    SETTINGS_READ(Domain.SETTINGS, "m.ppr-settings-read"),
    SETTINGS_MANAGE(Domain.SETTINGS, "m.ppr-settings-manage"),
    DIAGNOSTICS_READ(Domain.OVERSIGHT, "m.ppr-diagnostics-read"),
    AUDIT_READ(Domain.OVERSIGHT, "m.ppr-audit-read"),
    STAFF_READ(Domain.STAFF, "m.ppr-staff-read"),
    STAFF_MANAGE(Domain.STAFF, "m.ppr-staff-manage");

    /** Regroupement d'affichage, dans l'ordre de la page Profils. */
    public enum Domain {
        TENANTS("m.ppd-tenants"),
        LICENSES("m.ppd-licenses"),
        TECHNICAL("m.ppd-technical"),
        CRM("m.ppd-crm"),
        SUPPORT("m.ppd-support"),
        CATALOG("m.ppd-catalog"),
        SETTINGS("m.ppd-settings"),
        OVERSIGHT("m.ppd-oversight"),
        STAFF("m.ppd-staff");

        private final String messageKey;

        Domain(String messageKey) { this.messageKey = messageKey; }

        public String label() { return Messages.msg(messageKey); }
    }

    private final Domain domain;
    private final String messageKey;

    PlatformPermission(Domain domain, String messageKey) {
        this.domain = domain;
        this.messageKey = messageKey;
    }

    public Domain domain() { return domain; }

    /** Intitulé du droit dans la langue de la requête. */
    public String label() {
        return Messages.msg(messageKey);
    }

    public static PlatformPermission ofCode(String code) {
        if (code == null) return null;
        try { return valueOf(code); } catch (IllegalArgumentException e) { return null; }
    }
}
