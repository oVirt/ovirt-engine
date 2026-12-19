package org.ovirt.engine.core.common.businessentities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.Set;
import java.util.stream.Collectors;

import javax.validation.ConstraintViolation;
import javax.validation.groups.Default;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.ovirt.engine.core.common.utils.ValidationUtils;
import org.ovirt.engine.core.common.validation.group.CreateEntity;
import org.ovirt.engine.core.common.validation.group.ImportClonedEntity;
import org.ovirt.engine.core.common.validation.group.ImportEntity;
import org.ovirt.engine.core.common.validation.group.UpdateEntity;

public class VmTemplateValidationTest {

    private static final String VERSION_NAME_MAX = "VALIDATION_VM_TEMPLATE_VERSION_NAME_MAX";

    @ParameterizedTest
    @ValueSource(classes = { Default.class, CreateEntity.class, UpdateEntity.class,
        ImportEntity.class, ImportClonedEntity.class })
    public void templateVersionNameTooLongIsRejected(Class<?> group) {
        assertEquals(Set.of(VERSION_NAME_MAX), versionNameViolations(
                BusinessEntitiesDefinitions.VM_TEMPLATE_VERSION_NAME_SIZE + 1, group));
    }

    @ParameterizedTest
    @ValueSource(classes = { Default.class, CreateEntity.class, UpdateEntity.class,
        ImportEntity.class, ImportClonedEntity.class })
    public void templateVersionNameAtMaxLengthIsAccepted(Class<?> group) {
        assertTrue(versionNameViolations(
                BusinessEntitiesDefinitions.VM_TEMPLATE_VERSION_NAME_SIZE, group).isEmpty());
    }

    private static Set<String> versionNameViolations(int length, Class<?> group) {
        VmTemplate template = new VmTemplate();
        template.setTemplateVersionName(String.join("", Collections.nCopies(length, "a")));
        Set<ConstraintViolation<VmTemplate>> violations =
                ValidationUtils.getValidator().validateProperty(template, "templateVersionName", group);
        return violations.stream()
                .map(ConstraintViolation::getMessage)
                .collect(Collectors.toSet());
    }
}
