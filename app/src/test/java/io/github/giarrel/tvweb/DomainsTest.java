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
    }

    @Test
    public void findsSite() {
        assertEquals("beispiel.de", Domains.site("https://www.Video.beispiel.de/x?a=b|c"));
        assertEquals("t3n.de", Domains.site("https://www.t3n.de/"));
        assertEquals("bbc.co.uk", Domains.site("https://www.bbc.co.uk/"));
        assertEquals("10.0.2.2", Domains.site("http://10.0.2.2:8000/"));
        assertNull(Domains.site("about:blank"));
    }
}
