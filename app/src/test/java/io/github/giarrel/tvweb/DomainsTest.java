package io.github.giarrel.tvweb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class DomainsTest {
    @Test
    public void normalizesInput() {
        assertEquals("https://beispiel.de", Domains.normalize(" beispiel.de "));
        assertEquals("http://10.0.2.2:8000/a", Domains.normalize("http://10.0.2.2:8000/a"));
        assertNull(Domains.normalize(""));
        assertNull(Domains.normalize("kein link"));
        assertNull(Domains.normalize("beispiel"));
        assertNull(Domains.normalize("file:///etc/hosts"));
        assertEquals("https://Beispiel.de", Domains.normalize("Https://Beispiel.de"));
    }

    @Test
    public void findsSite() {
        assertEquals("beispiel.de", Domains.site("https://www.Video.beispiel.de/x?a=b|c"));
        assertEquals("t3n.de", Domains.site("https://www.t3n.de/"));
        assertEquals("bbc.co.uk", Domains.site("https://www.bbc.co.uk/"));
        assertEquals("10.0.2.2", Domains.site("http://10.0.2.2:8000/"));
        assertNull(Domains.site("about:blank"));
        assertNull(Domains.site("https:///"));
    }

    @Test
    public void unusualAddressesKeepTheirSite() {
        assertEquals("fremd.de", Domains.site("https://boese_seite.fremd.de/"));
        assertEquals("fremd.de", Domains.site("https://fremd.de/a|b[1]{2} ^"));
        assertEquals("fremd.de", Domains.site("https://beispiel.de@fremd.de/"));
        assertEquals("fremd.de", Domains.site("https://beispiel.de:x@fremd.de:443"));
        assertEquals("fremd.de", Domains.site("https://fremd.de\\@beispiel.de/"));
        assertEquals("fremd.de", Domains.site("https://www.fremd.de./"));
        assertEquals("xn--mller-kva.de", Domains.site("https://www.müller.de/"));
        assertEquals("[::1]", Domains.site("http://[::1]:8000/"));
    }
}
