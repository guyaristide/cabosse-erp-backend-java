package com.ntech.cabosse.staff.service;

import com.ntech.cabosse.staff.entity.PlatformPermission;
import jakarta.enterprise.util.Nonbinding;
import jakarta.interceptor.InterceptorBinding;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Droit du back-office exigé par un point d'entrée (SAAS-35). Vient en
 * plus du rôle plateforme, jamais à sa place : le rôle ouvre la porte du
 * back-office, ce droit dit ce qu'on peut y faire.
 */
@InterceptorBinding
@Retention(RetentionPolicy.RUNTIME)
@Target({ ElementType.METHOD, ElementType.TYPE })
public @interface RequiresPlatformPermission {

    /** Droits acceptés. L'un d'eux suffit. */
    @Nonbinding PlatformPermission[] value();
}
