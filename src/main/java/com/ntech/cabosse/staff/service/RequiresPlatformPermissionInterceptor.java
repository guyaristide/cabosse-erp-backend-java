package com.ntech.cabosse.staff.service;

import com.ntech.cabosse.shared.audit.AuditEventType;
import com.ntech.cabosse.shared.audit.AuditService;
import com.ntech.cabosse.shared.exception.ForbiddenException;
import com.ntech.cabosse.shared.i18n.Messages;
import com.ntech.cabosse.shared.tenant.TenantContext;
import com.ntech.cabosse.staff.entity.PlatformPermission;
import io.quarkus.vertx.http.runtime.CurrentVertxRequest;
import io.vertx.core.http.HttpServerRequest;
import jakarta.annotation.Priority;
import jakarta.inject.Inject;
import jakarta.interceptor.AroundInvoke;
import jakarta.interceptor.Interceptor;
import jakarta.interceptor.InvocationContext;
import org.eclipse.microprofile.jwt.JsonWebToken;
import org.jboss.logging.Logger;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Applique {@link RequiresPlatformPermission} à chaque appel. Un refus se
 * journalise : une suite de refus sur un même agent se lit dans l'audit.
 */
@RequiresPlatformPermission({})
@Interceptor
@Priority(Interceptor.Priority.APPLICATION + 10)
public class RequiresPlatformPermissionInterceptor {

    private static final Logger LOG = Logger.getLogger(RequiresPlatformPermissionInterceptor.class);

    @Inject PlatformPermissionResolver resolver;
    @Inject AuditService audit;
    @Inject TenantContext tenantContext;
    @Inject JsonWebToken jwt;
    @Inject CurrentVertxRequest currentRequest;

    @AroundInvoke
    public Object check(InvocationContext ctx) throws Exception {
        RequiresPlatformPermission annotation = ctx.getMethod().getAnnotation(RequiresPlatformPermission.class);
        if (annotation == null) {
            annotation = ctx.getMethod().getDeclaringClass().getAnnotation(RequiresPlatformPermission.class);
        }
        if (annotation == null || annotation.value().length == 0) {
            return ctx.proceed();
        }
        Set<PlatformPermission> granted = resolver.current();
        if (Arrays.stream(annotation.value()).noneMatch(granted::contains)) {
            recordDenied(annotation.value());
            throw new ForbiddenException(message(annotation.value()));
        }
        return ctx.proceed();
    }

    private void recordDenied(PlatformPermission[] required) {
        try {
            String code = Arrays.stream(required).map(Enum::name).collect(Collectors.joining(","));
            HttpServerRequest http = currentRequest.getCurrent() == null
                    ? null : currentRequest.getCurrent().request();
            String method = http != null ? http.method().name() : null;
            String path = http != null ? http.path() : null;
            String email;
            try { email = jwt.getName(); } catch (Exception e) { email = null; }
            audit.event(AuditEventType.PERMISSION_DENIED)
                    .actor(email, tenantContext.userId())
                    .target("platform_permission", code, code)
                    .tenant(tenantContext.tenantIdOrNull(), null)
                    .description("Droit du back-office " + code + " refusé sur " + method + " " + path)
                    .payload(Map.of(
                            "permission", code,
                            "path", path == null ? "" : path,
                            "method", method == null ? "" : method))
                    .record();
        } catch (Exception e) {
            LOG.warnf(e, "Refus de droit non journalisé");
        }
    }

    private static String message(PlatformPermission[] required) {
        if (required.length == 1) {
            return Messages.msg("m.per-permission-required", required[0].label());
        }
        String list = Arrays.stream(required)
                .map(p -> Messages.msg("m.per-quoted-right", p.label()))
                .reduce((a, b) -> a + ", " + b).orElse("");
        return Messages.msg("m.per-one-of-permissions-required", list);
    }
}
