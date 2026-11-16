package org.ovirt.engine.core;

import java.io.IOException;
import java.util.Map;

import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;

import org.apache.commons.lang.StringUtils;
import org.ovirt.engine.core.aaa.SsoOAuthServiceUtils;
import org.ovirt.engine.core.aaa.filters.FiltersHelper;
import org.ovirt.engine.core.utils.EngineLocalConfig;
import org.ovirt.engine.core.uutils.net.URLBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class LogoutServlet extends HttpServlet {
    private static final long serialVersionUID = 5429007478757020118L;

    private static final Logger log = LoggerFactory.getLogger(LogoutServlet.class);

    @Override
    protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String errorDescription = null;
        String error = null;
        try {
            Map<String, Object> revokeResponse = SsoOAuthServiceUtils.revoke(
                    (String) request.getSession(true).getAttribute(WelcomeUtils.TOKEN));
            errorDescription = (String) revokeResponse.get(WelcomeUtils.ERROR_DESCRIPTION);
            error = (String) revokeResponse.get(WelcomeUtils.ERROR);
            HttpSession session = request.getSession();
            if (session != null) {
                session.invalidate();
            }
        } catch (Exception ex) {
            log.error("Unable to logout user: {}", ex.getMessage());
        }

        // Keycloak rejects redirect URIs carrying OIDC response param names -
        // RedirectUtils.FORBIDDEN_OIDC_PARAMS, incl. error / error_description
        // (https://github.com/keycloak/keycloak/pull/49959) - so pass revoke
        // errors under our own names and emit no params on success
        String redirectUri = WelcomeUtils.getOauth2CallbackUrl(request);
        if (StringUtils.isNotEmpty(errorDescription)) {
            redirectUri = new URLBuilder(redirectUri)
                    .addParameter(FiltersHelper.Constants.OAUTH_ERROR_DESCRIPTION, errorDescription)
                    .addParameter(FiltersHelper.Constants.OAUTH_ERROR, StringUtils.defaultIfEmpty(error, "")).build();
        }

        if (StringUtils.isEmpty(errorDescription) &&
                EngineLocalConfig.getInstance().getBoolean("ENGINE_SSO_ENABLE_EXTERNAL_SSO")) {
            String logoutUrl = FiltersHelper.getSchemeHostPort(request)
                    + EngineLocalConfig.getInstance().getProperty("ENGINE_SSO_EXTERNAL_SSO_LOGOUT_URI");
            if (StringUtils.isNotEmpty(logoutUrl)) {
                redirectUri = new URLBuilder(logoutUrl).addParameter("logout", redirectUri).build();
            }
        }
        response.sendRedirect(redirectUri);
    }
}
