package org.ovirt.engine.core.bll;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;

import javax.inject.Inject;

import org.ovirt.engine.api.extensions.ExtMap;
import org.ovirt.engine.api.extensions.aaa.Authz.GroupRecord;
import org.ovirt.engine.api.extensions.aaa.Authz.PrincipalRecord;
import org.ovirt.engine.core.aaa.SsoOAuthServiceUtils;
import org.ovirt.engine.core.bll.aaa.DirectoryUtils;
import org.ovirt.engine.core.bll.context.EngineContext;
import org.ovirt.engine.core.common.businessentities.aaa.AuthzGroup;
import org.ovirt.engine.core.common.businessentities.aaa.DbGroup;
import org.ovirt.engine.core.common.businessentities.aaa.DbUser;
import org.ovirt.engine.core.common.queries.IdQueryParameters;
import org.ovirt.engine.core.compat.Guid;
import org.ovirt.engine.core.dao.DbGroupDao;
import org.ovirt.engine.core.dao.DbUserDao;
import org.ovirt.engine.core.utils.EngineLocalConfig;

public class GetAuthzGroupsByUserIdQuery<P extends IdQueryParameters> extends QueriesCommandBase<P> {
    @Inject
    private DbUserDao dbUserDao;

    @Inject
    private DirectoryUtils directoryUtils;

    @Inject
    private DbGroupDao dbGroupDao;

    public GetAuthzGroupsByUserIdQuery(P parameters, EngineContext engineContext) {
        super(parameters, engineContext);
    }

    @Override
    protected void executeQueryCommand() {
        DbUser dbUser = dbUserDao.get(getParameters().getId());
        DbUser sessionUser = getUser();
        if (dbUser != null
                && EngineLocalConfig.getInstance().getBoolean("ENGINE_SSO_ENABLE_EXTERNAL_SSO")
                && sessionUser != null
                && dbUser.getId().equals(sessionUser.getId())) {
            getQueryReturnValue().setReturnValue(getSessionGroups(sessionUser));
        } else {
            getQueryReturnValue().setReturnValue(getDirectoryUser(dbUser));
        }
    }

    private Collection<AuthzGroup> getSessionGroups(DbUser sessionUser) {
        Collection<AuthzGroup> groups = new ArrayList<>();
        // External SSO resolves authenticated claims to database group IDs at login.
        // Use these memberships only for the caller's own query. The directory
        // extension may not support a subsequent lookup of those memberships.
        for (Guid groupId : sessionUser.getGroupIds()) {
            DbGroup group = dbGroupDao.get(groupId);
            if (group != null) {
                // The REST mapper encodes this external ID, matching the stored
                // group's domain_entry_id used by VM Portal to resolve permits.
                groups.add(new AuthzGroup(group.getDomain(), group.getNamespace(),
                        group.getName(), group.getExternalId()));
            }
        }
        return groups;
    }

    Collection<AuthzGroup> getDirectoryUser(DbUser dbUser) {

        Collection<AuthzGroup> groups = new ArrayList<>();
        if (dbUser != null) {
            Map<String, Object> response = SsoOAuthServiceUtils.findPrincipalsByIds(
                getSessionDataContainer().getSsoAccessToken(getParameters().getSessionId()),
                dbUser.getDomain(),
                dbUser.getNamespace(),
                Arrays.asList(dbUser.getExternalId()),
                true,
                true);

            Collection<ExtMap> principalRecords = Collections.emptyList();
            if (response.containsKey("result")) {
                principalRecords = (Collection<ExtMap>) response.get("result");
            }

            if (!principalRecords.isEmpty()) {
                ExtMap principalRecord = principalRecords.iterator().next();
                directoryUtils.flatGroups(principalRecord);
                for (ExtMap group : principalRecord.<Collection<ExtMap>>get(PrincipalRecord.GROUPS, Collections.<ExtMap>emptyList())) {
                    groups.add(
                        new AuthzGroup(
                            dbUser.getDomain(),
                            group.get(GroupRecord.NAMESPACE),
                            group.get(GroupRecord.NAME),
                            group.get(GroupRecord.ID)
                        )
                    );
                }
            }
        }

        return groups;
    }
}
