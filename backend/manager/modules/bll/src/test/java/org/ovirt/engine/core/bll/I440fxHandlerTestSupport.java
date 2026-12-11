package org.ovirt.engine.core.bll;

import org.ovirt.engine.core.dal.dbbroker.auditloghandling.AuditLogDirector;
import org.ovirt.engine.core.dao.VdsDao;
import org.ovirt.engine.core.dao.VmDynamicDao;

/**
 * Test support for the CDI-dependent i440fx handlers: builds them with their
 * injected collaborators supplied directly, so command tests can exercise real
 * handler behavior without reflection or a CDI container.
 */
public final class I440fxHandlerTestSupport {

    private I440fxHandlerTestSupport() {
    }

    public static EmulatedMachinePinningHandler pinningHandler(VdsDao vdsDao) {
        EmulatedMachinePinningHandler handler = new EmulatedMachinePinningHandler();
        handler.vdsDao = vdsDao;
        return handler;
    }

    public static I440fxRaiseHandler raiseHandler(VdsDao vdsDao, VmDynamicDao vmDynamicDao,
            AuditLogDirector auditLogDirector) {
        I440fxRaiseHandler handler = new I440fxRaiseHandler();
        handler.vdsDao = vdsDao;
        handler.vmDynamicDao = vmDynamicDao;
        handler.auditLogDirector = auditLogDirector;
        return handler;
    }
}
