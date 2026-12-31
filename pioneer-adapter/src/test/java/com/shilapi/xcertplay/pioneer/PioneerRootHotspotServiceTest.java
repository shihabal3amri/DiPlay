package com.shilapi.xcertplay.pioneer;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import java.io.File;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 25, manifest = Config.NONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PioneerRootHotspotServiceTest {
    private static final String TOKEN="0123456789abcdef0123456789abcdef";
    @Test public void disabledAdaptationOnlyAllowsPreviouslyAuthorizedCleanup() {
        for(String action:new String[]{"PREPARE","PREPARE_LOCAL_ONLY","RESUME_LOCAL_ONLY","START","START_AP_ONLY","EARLY_AP","EARLY_AP_5GHZ","OBSERVE_FIRST_5GHZ","FIVE_GHZ","FIREWALL","STATUS","STOP"}) {
            assertFalse(PioneerRootHotspotService.hotspotAllowed(action,TOKEN,true,false));
            assertTrue(PioneerRootHotspotService.hotspotAllowed(action,TOKEN,true,true));
        }
        for(String action:new String[]{"STOP_OWNED","RELEASE"}) {
            assertTrue(PioneerRootHotspotService.hotspotAllowed(action,TOKEN,true,false));
            assertFalse(PioneerRootHotspotService.hotspotAllowed(action,TOKEN,false,true));
        }
    }
    @Test public void unconfirmedGateCannotAuthorizeAnotherMutation() {
        assertTrue(PioneerRootHotspotService.firstSelectUnknown("ERROR FIRST_SELECT_GATE_UNKNOWN child_not_reaped"));
        assertTrue(PioneerRootHotspotService.firstSelectUnknown("state=DETACH_UNCONFIRMED"));
        assertTrue(PioneerRootHotspotService.firstSelectUnknown("state=APPLIED\nERROR EARLY_AP_COMPLETION_UNKNOWN"));
        assertTrue(PioneerRootHotspotService.firstSelectUnknown("state=NO_MATCH\nERROR EARLY_AP_COMPLETION_UNKNOWN"));
        assertFalse(PioneerRootHotspotService.firstSelectUnknown("state=NO_MATCH"));
        assertFalse(PioneerRootHotspotService.firstSelectUnknown("state=APPLIED"));
    }
    @Test public void earlyKnownFailureUsesFailedContractAndLegacyTextContractIsPreserved() {
        String error="ERROR Failed: AP failed\nRESULT: ERROR\n";
        assertTrue(PioneerRootHotspotService.earlyConfirmedFailure("EARLY_AP",error));
        assertTrue(PioneerRootHotspotService.earlyConfirmedFailure("EARLY_AP_5GHZ",error));
        assertFalse(PioneerRootHotspotService.earlyConfirmedFailure("START_AP_ONLY",error));
        assertFalse(PioneerRootHotspotService.earlyConfirmedFailure("EARLY_AP",
            "ERROR EARLY_AP_COMPLETION_UNKNOWN\nRESULT: ERROR\n"));
        assertEquals("FAILED", PioneerRootIpc.failureCompletion(true,new IllegalStateException(error)));
        assertEquals("UNKNOWN", PioneerRootIpc.failureCompletion(true,
            new PioneerRootIpc.CompletionUnknown("EARLY_AP_COMPLETION_UNKNOWN")));
    }
    @Test public void durablePendingSurvivesServiceRecreationButIsBootScoped() throws Exception {
        File files=Files.createTempDirectory("early-ap-journal").toFile();
        File journal=new File(files,"pioneer-early-ap.json");
        try {
            assertFalse(PioneerRootHotspotService.earlyApPending(files,"boot-a"));
            Files.write(journal.toPath(),"{\"boot\":\"boot-a\",\"pending\":true}".getBytes(StandardCharsets.UTF_8));
            assertTrue(PioneerRootHotspotService.earlyApPending(files,"boot-a"));
            assertTrue(PioneerRootHotspotService.earlyApPending(files,"boot-a"));
            assertFalse(PioneerRootHotspotService.earlyApPending(files,"boot-b"));
            Files.write(journal.toPath(),"{\"boot\":\"boot-a\",\"pending\":false}".getBytes(StandardCharsets.UTF_8));
            assertFalse(PioneerRootHotspotService.earlyApPending(files,"boot-a"));
            Files.write(journal.toPath(),"torn".getBytes(StandardCharsets.UTF_8));
            assertTrue(PioneerRootHotspotService.earlyApPending(files,"boot-a"));
        } finally { journal.delete(); files.delete(); }
    }
    @Test public void rpcCannotLaunchWorkerOrInjectAnActionOrLease() {
        for(String action:new String[]{"WORKER","PREPARE; reboot","","start"})
            assertFalse(PioneerRootHotspotService.hotspotAllowed(action,TOKEN,true,true));
        for(String token:new String[]{"",TOKEN+"/../x",TOKEN.toUpperCase(),"abcd"})
            assertFalse(PioneerRootHotspotService.hotspotAllowed("PREPARE",token,true,true));
    }
}
