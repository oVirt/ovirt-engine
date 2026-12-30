package org.ovirt.engine.core.bll;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.ovirt.engine.api.extensions.Base;
import org.ovirt.engine.core.bll.aaa.DirectoryUtils;
import org.ovirt.engine.core.common.businessentities.aaa.AuthzGroup;
import org.ovirt.engine.core.common.businessentities.aaa.DbGroup;
import org.ovirt.engine.core.common.businessentities.aaa.DbUser;
import org.ovirt.engine.core.common.queries.IdQueryParameters;
import org.ovirt.engine.core.common.utils.Pair;
import org.ovirt.engine.core.compat.Guid;
import org.ovirt.engine.core.dao.DbGroupDao;
import org.ovirt.engine.core.dao.DbUserDao;
import org.ovirt.engine.core.extensions.mgr.ExtensionProxy;
import org.ovirt.engine.core.utils.EngineLocalConfig;

class GetAuthzGroupsByUserIdQueryTest extends
        AbstractUserQueryTest<IdQueryParameters, GetAuthzGroupsByUserIdQuery<IdQueryParameters>> {

    private static final Guid USER_ID = Guid.newGuid();
    private static final Guid OTHER_USER_ID = Guid.newGuid();
    private static final String DOMAIN = "custom-authz";

    @Mock
    private DbUserDao dbUserDao;

    @Mock
    private DbGroupDao dbGroupDao;

    @Mock
    private DirectoryUtils directoryUtils;

    private DbUser requestedUser;

    @BeforeEach
    void setUpExternalSsoSession() {
        setExternalSsoEnabled(true);
        requestedUser = user(USER_ID);
        when(getQueryParameters().getId()).thenReturn(USER_ID);
        when(dbUserDao.get(USER_ID)).thenReturn(requestedUser);
        when(getUser().getId()).thenReturn(USER_ID);
        when(getUser().getGroupIds()).thenReturn(Collections.emptyList());
        doReturn(List.of(extension(DOMAIN, "aaa.misc.http.authz"))).when(getQuery()).getLoadedExtensions();
    }

    @Test
    void selfQueryReturnsStoredExternalGroupIdentity() {
        DbGroup group = group("provider-group-id", DOMAIN, "group namespace", "session-group");
        when(getUser().getGroupIds()).thenReturn(Collections.singletonList(group.getId()));
        when(dbGroupDao.get(group.getId())).thenReturn(group);

        getQuery().executeQueryCommand();

        assertEquals(1, result().size());
        assertGroup(group, result().iterator().next());
        verify(dbGroupDao).get(group.getId());
        verify(getQuery(), never()).getDirectoryUser(any(DbUser.class));
        verifyNoInteractions(directoryUtils);
    }

    @Test
    void selfQueryPreservesBuiltInGroupsWithEmptyDomain() {
        DbGroup group = group("builtin-administrator-id", "", "", "ovirt-administrator");
        when(getUser().getGroupIds()).thenReturn(Collections.singletonList(group.getId()));
        when(dbGroupDao.get(group.getId())).thenReturn(group);

        getQuery().executeQueryCommand();

        assertEquals(1, result().size());
        assertGroup(group, result().iterator().next());
        verify(getQuery(), never()).getDirectoryUser(any(DbUser.class));
    }

    @Test
    void selfQueryKeepsSameNamedGroupsInDifferentDomainsDistinct() {
        DbGroup first = group("first-provider-id", DOMAIN, "first namespace", "shared-name");
        DbGroup second = group("second-provider-id", "other-authz", "second namespace", "shared-name");
        when(getUser().getGroupIds()).thenReturn(Arrays.asList(first.getId(), second.getId()));
        when(dbGroupDao.get(first.getId())).thenReturn(first);
        when(dbGroupDao.get(second.getId())).thenReturn(second);

        getQuery().executeQueryCommand();

        assertEquals(2, result().size());
        Map<String, AuthzGroup> groupsByExternalId = result().stream()
                .collect(Collectors.toMap(AuthzGroup::getId, Function.identity()));
        assertGroup(first, groupsByExternalId.get(first.getExternalId()));
        assertGroup(second, groupsByExternalId.get(second.getExternalId()));
        verify(getQuery(), never()).getDirectoryUser(any(DbUser.class));
    }

    @Test
    void selfQueryWithEmptyMembershipDoesNotUseDirectoryLookup() {
        getQuery().executeQueryCommand();

        assertTrue(result().isEmpty());
        verify(getQuery(), never()).getDirectoryUser(any(DbUser.class));
        verifyNoInteractions(dbGroupDao, directoryUtils);
    }

    @Test
    void selfQuerySkipsDeletedGroupsAndKeepsExistingGroups() {
        Guid deletedGroupId = Guid.newGuid();
        DbGroup survivingGroup = group("surviving-provider-id", DOMAIN, "*", "surviving-group");
        when(getUser().getGroupIds()).thenReturn(Arrays.asList(deletedGroupId, survivingGroup.getId()));
        when(dbGroupDao.get(deletedGroupId)).thenReturn(null);
        when(dbGroupDao.get(survivingGroup.getId())).thenReturn(survivingGroup);

        getQuery().executeQueryCommand();

        assertEquals(1, result().size());
        assertGroup(survivingGroup, result().iterator().next());
        verify(dbGroupDao).get(deletedGroupId);
        verify(getQuery(), never()).getDirectoryUser(any(DbUser.class));
    }

    @Test
    void selfQueryWithOnlyDeletedGroupsReturnsEmpty() {
        Guid deletedGroupId = Guid.newGuid();
        when(getUser().getGroupIds()).thenReturn(Collections.singletonList(deletedGroupId));
        when(dbGroupDao.get(deletedGroupId)).thenReturn(null);

        getQuery().executeQueryCommand();

        assertTrue(result().isEmpty());
        verify(dbGroupDao).get(deletedGroupId);
        verify(getQuery(), never()).getDirectoryUser(any(DbUser.class));
    }

    @Test
    void anotherUserQueryDoesNotReturnCallerGroups() {
        assertOtherUserUsesDirectory();
    }

    @Test
    void administratorQueryForAnotherUserDoesNotReturnCallerGroups() {
        when(getUser().isAdmin()).thenReturn(true);

        assertOtherUserUsesDirectory();
    }

    @Test
    void queryWithoutSessionUserRetainsDirectoryLookup() {
        doReturn(null).when(getQuery()).getUser();

        assertDirectoryLookup(requestedUser);
    }

    @Test
    void missingDatabaseUserRetainsEmptyResult() {
        when(dbUserDao.get(USER_ID)).thenReturn(null);
        when(getUser().getGroupIds()).thenReturn(Collections.singletonList(Guid.newGuid()));

        getQuery().executeQueryCommand();

        assertTrue(result().isEmpty());
        verify(getQuery()).getDirectoryUser(null);
        verifyNoInteractions(dbGroupDao, directoryUtils);
    }

    @Test
    void legacyAuthenticationSelfQueryRetainsDirectoryLookup() {
        setExternalSsoEnabled(false);
        when(getUser().getGroupIds()).thenReturn(Collections.singletonList(Guid.newGuid()));

        assertDirectoryLookup(requestedUser);
    }

    @Test
    void selfQueryWithLiveProviderRetainsDirectoryLookup() {
        doReturn(List.of(extension(DOMAIN, "aaa.jdbc.authz"), extension("keycloak-authz", "aaa.misc.http.authz")))
                .when(getQuery()).getLoadedExtensions();

        assertDirectoryLookup(requestedUser);
    }

    @Test
    void selfQueryWithLiveProviderPreservesEmptyDirectoryMembership() {
        doReturn(List.of(extension(DOMAIN, "aaa.jdbc.authz"))).when(getQuery()).getLoadedExtensions();
        when(getUser().getGroupIds()).thenReturn(Collections.singletonList(Guid.newGuid()));
        doReturn(Collections.emptyList()).when(getQuery()).getDirectoryUser(requestedUser);

        getQuery().executeQueryCommand();

        assertTrue(result().isEmpty());
        verify(getQuery()).getDirectoryUser(requestedUser);
        verifyNoInteractions(dbGroupDao);
    }

    private void assertOtherUserUsesDirectory() {
        DbUser otherUser = user(OTHER_USER_ID);
        when(getQueryParameters().getId()).thenReturn(OTHER_USER_ID);
        when(dbUserDao.get(OTHER_USER_ID)).thenReturn(otherUser);
        when(getUser().getGroupIds()).thenReturn(Collections.singletonList(Guid.newGuid()));

        assertDirectoryLookup(otherUser);
    }

    private void assertDirectoryLookup(DbUser user) {
        Collection<AuthzGroup> directoryGroups = Collections.singletonList(
                new AuthzGroup(DOMAIN, "directory namespace", "directory-group", "directory-id"));
        doReturn(directoryGroups).when(getQuery()).getDirectoryUser(user);

        getQuery().executeQueryCommand();

        assertSame(directoryGroups, result());
        verify(getQuery()).getDirectoryUser(user);
        verifyNoInteractions(dbGroupDao);
    }

    private Collection<AuthzGroup> result() {
        return getQuery().getQueryReturnValue().getReturnValue();
    }

    private static void setExternalSsoEnabled(boolean enabled) {
        Map<String, String> values = BaseCommandTest.mockEngineLocalConfiguration()
                .collect(Collectors.toMap(Pair::getFirst, Pair::getSecond));
        values.put("ENGINE_SSO_ENABLE_EXTERNAL_SSO", Boolean.toString(enabled));
        EngineLocalConfig.getInstance(values);
    }

    private static DbUser user(Guid id) {
        DbUser user = new DbUser();
        user.setId(id);
        user.setDomain(DOMAIN);
        return user;
    }

    private static ExtensionProxy extension(String instanceName, String extensionName) {
        ExtensionProxy extension = new ExtensionProxy(null, null);
        extension.getContext().put(Base.ContextKeys.INSTANCE_NAME, instanceName);
        extension.getContext().put(Base.ContextKeys.EXTENSION_NAME, extensionName);
        return extension;
    }

    private static DbGroup group(String externalId, String domain, String namespace, String name) {
        DbGroup group = new DbGroup();
        group.setId(Guid.newGuid());
        group.setExternalId(externalId);
        group.setDomain(domain);
        group.setNamespace(namespace);
        group.setName(name);
        return group;
    }

    private static void assertGroup(DbGroup expected, AuthzGroup actual) {
        assertEquals(expected.getExternalId(), actual.getId());
        assertEquals(expected.getDomain(), actual.getAuthz());
        assertEquals(expected.getNamespace(), actual.getNamespace());
        assertEquals(expected.getName(), actual.getName());
    }
}
