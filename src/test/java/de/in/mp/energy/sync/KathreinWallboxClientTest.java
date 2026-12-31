package de.in.mp.energy.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import de.in.mp.energy.sync.EnergyDeviceModels.DeviceSnapshot;

class KathreinWallboxClientTest {

    @Test
    void resetsStatisticFilterBeforeFetchingMultiPageMultiRfidSessions() throws Exception {
        EnergyHttpHelper httpHelper = mock(EnergyHttpHelper.class);
        KathreinWallboxClient client = new KathreinWallboxClient(httpHelper);

        EnergyDataSource source = new EnergyDataSource();
        source.setBaseUrl("https://wallbox.tbs10.duckdns.org");
        source.setUsername("operator");
        source.setTrustSelfSigned(true);

        when(httpHelper.get(
                "https://wallbox.tbs10.duckdns.org/wallbox/login.php?action=login&account=operator&pass=secret",
                true))
                .thenReturn("""
                        {"login":{"status":"ok","token":"tok-123"}}
                        """);

        when(httpHelper.get(
                "https://wallbox.tbs10.duckdns.org/wallbox/info.php?action=load_remote_statistic&user=tok-123&client=all&start=-1&end=-1&token=-1&group=-1",
                true))
                .thenReturn("""
                        {"status":"ok"}
                        """);

        when(httpHelper.get(
                "https://wallbox.tbs10.duckdns.org/wallbox/info.php?action=get_remote_statistic&user=tok-123&index=0",
                true))
                .thenReturn("""
                        {
                          "status":"ok",
                          "table_pages":2,
                          "tbl_remote_statistic":[
                            {"remoteId":428,"status":"loading_done","user":"9333A680","energy":39882,"stop":"2026-12-30 12:44:00"},
                            {"remoteId":427,"status":"loading_done","user":"7E929E80","energy":27200,"stop":"2026-12-29 10:07:00"},
                            {"remoteId":426,"status":"loading_done","user":"040D57DA551391","energy":26000,"stop":"2026-12-28 17:19:00"}
                          ]
                        }
                        """);

        when(httpHelper.get(
                "https://wallbox.tbs10.duckdns.org/wallbox/info.php?action=get_remote_statistic&user=tok-123&index=1",
                true))
                .thenReturn("""
                        {
                          "status":"ok",
                          "table_pages":2,
                          "tbl_remote_statistic":[
                            {"remoteId":424,"status":"loading_done","user":"04968ADA551390","energy":42660,"stop":"2026-12-27 14:30:00"}
                          ]
                        }
                        """);

        when(httpHelper.get(
                eq("https://wallbox.tbs10.duckdns.org/wallbox/pairing.php?action=get_pairings&user=tok-123"),
                anyBoolean()))
                .thenReturn("""
                        {"tbl_pairing":[]}
                        """);

        DeviceSnapshot snapshot = client.fetch(source, "secret");

        assertThat(snapshot.sessions()).hasSize(4);
        assertThat(snapshot.sessions()).extracting(s -> s.userTag())
                .containsExactly("9333A680", "7E929E80", "040D57DA551391", "04968ADA551390");
        assertThat(snapshot.sessions().get(0).energyKwh()).isEqualByComparingTo(new BigDecimal("39.882"));
        assertThat(snapshot.sessions().get(0).stopDate()).isEqualTo(LocalDate.of(2026, 12, 30));

        InOrder order = inOrder(httpHelper);
        order.verify(httpHelper).get(
                "https://wallbox.tbs10.duckdns.org/wallbox/info.php?action=load_remote_statistic&user=tok-123&client=all&start=-1&end=-1&token=-1&group=-1",
                true);
        order.verify(httpHelper).get(
                "https://wallbox.tbs10.duckdns.org/wallbox/info.php?action=get_remote_statistic&user=tok-123&index=0",
                true);
        order.verify(httpHelper).get(
                "https://wallbox.tbs10.duckdns.org/wallbox/info.php?action=get_remote_statistic&user=tok-123&index=1",
                true);
    }

    @Test
    void fallsBackToNonMeshClientParamWhenAllClientResetFails() throws Exception {
        EnergyHttpHelper httpHelper = mock(EnergyHttpHelper.class);
        KathreinWallboxClient client = new KathreinWallboxClient(httpHelper);

        EnergyDataSource source = new EnergyDataSource();
        source.setBaseUrl("https://wallbox.tbs10.duckdns.org");
        source.setTrustSelfSigned(true);

        when(httpHelper.get(
                "https://wallbox.tbs10.duckdns.org/wallbox/login.php?action=login&account=operator&pass=secret",
                true))
                .thenReturn("""
                        {"login":{"status":"ok","token":"tok-123"}}
                        """);
        when(httpHelper.get(
                "https://wallbox.tbs10.duckdns.org/wallbox/info.php?action=load_remote_statistic&user=tok-123&client=all&start=-1&end=-1&token=-1&group=-1",
                true))
                .thenReturn("""
                        {"status":"error"}
                        """);
        when(httpHelper.get(
                "https://wallbox.tbs10.duckdns.org/wallbox/info.php?action=load_remote_statistic&user=tok-123&client=-1&start=-1&end=-1&token=-1&group=-1",
                true))
                .thenReturn("""
                        {"status":"ok"}
                        """);
        when(httpHelper.get(
                "https://wallbox.tbs10.duckdns.org/wallbox/info.php?action=get_remote_statistic&user=tok-123&index=0",
                true))
                .thenReturn("""
                        {"status":"ok","table_pages":1,"tbl_remote_statistic":[]}
                        """);

        DeviceSnapshot snapshot = client.fetch(source, "secret");
        assertThat(snapshot.sessions()).isEmpty();

        InOrder order = inOrder(httpHelper);
        order.verify(httpHelper).get(
                "https://wallbox.tbs10.duckdns.org/wallbox/info.php?action=load_remote_statistic&user=tok-123&client=all&start=-1&end=-1&token=-1&group=-1",
                true);
        order.verify(httpHelper).get(
                "https://wallbox.tbs10.duckdns.org/wallbox/info.php?action=load_remote_statistic&user=tok-123&client=-1&start=-1&end=-1&token=-1&group=-1",
                true);
        order.verify(httpHelper).get(
                "https://wallbox.tbs10.duckdns.org/wallbox/info.php?action=get_remote_statistic&user=tok-123&index=0",
                true);
    }
}
