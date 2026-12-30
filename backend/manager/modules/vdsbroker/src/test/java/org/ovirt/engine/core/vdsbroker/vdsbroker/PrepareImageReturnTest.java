package org.ovirt.engine.core.vdsbroker.vdsbroker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

public class PrepareImageReturnTest {

    @Test
    public void imagePathIsReadFromInfo() {
        Map<String, Object> response = createResponse(0, "Done");
        response.put("info", Map.of("path", "/path/to/image"));

        PrepareImageReturn prepareImageReturn = new PrepareImageReturn(response);

        assertEquals("/path/to/image", prepareImageReturn.getImagePath());
        assertEquals(0, prepareImageReturn.getStatus().code);
    }

    @Test
    public void errorStatusIsKeptWhenInfoIsMissing() {
        PrepareImageReturn prepareImageReturn =
                new PrepareImageReturn(createResponse(201, "Volume does not exist"));

        assertNull(prepareImageReturn.getImagePath());
        assertEquals(201, prepareImageReturn.getStatus().code);
        assertEquals("Volume does not exist", prepareImageReturn.getStatus().message);
    }

    private static Map<String, Object> createResponse(int code, String message) {
        Map<String, Object> status = new HashMap<>();
        status.put("code", code);
        status.put("message", message);
        Map<String, Object> response = new HashMap<>();
        response.put("status", status);
        return response;
    }
}
