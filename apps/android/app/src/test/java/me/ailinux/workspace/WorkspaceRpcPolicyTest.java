package me.ailinux.workspace;

import org.junit.Test;
import static org.junit.Assert.*;

public class WorkspaceRpcPolicyTest {
    @Test public void ordinaryCorrelatedErrorsDoNotInvalidateHealthyTransport() {
        assertTrue(WorkspaceRpcPolicy.nonFatalRequestError(true,"2.0",true,"",-32601,"Method not found"));
        assertTrue(WorkspaceRpcPolicy.nonFatalRequestError(true,"2.0",true,"",-32602,"Invalid params"));
        assertTrue(WorkspaceRpcPolicy.nonFatalRequestError(true,"2.0",true,"",-32603,"Internal error"));
    }
    @Test public void ambiguousAndAuthorizationErrorsStayFailClosed() {
        assertFalse(WorkspaceRpcPolicy.nonFatalRequestError(false,"2.0",true,"",-32602,"Invalid params"));
        assertFalse(WorkspaceRpcPolicy.nonFatalRequestError(true,"2.0",false,"",-32602,"Invalid params"));
        assertFalse(WorkspaceRpcPolicy.nonFatalRequestError(true,"2.0",true,"workspace/shared",-32602,"Invalid params"));
        assertFalse(WorkspaceRpcPolicy.nonFatalRequestError(true,"2.0",true,"",-32000,"Unknown error"));
        assertFalse(WorkspaceRpcPolicy.nonFatalRequestError(true,"2.0",true,"",-32602,"Invalid lease"));
        assertFalse(WorkspaceRpcPolicy.nonFatalRequestError(true,"2.0",true,"",-32603,"Authorization denied"));
        assertFalse(WorkspaceRpcPolicy.nonFatalRequestError(true,"2.0",true,"",-32601,"Session revoked"));
    }
}
