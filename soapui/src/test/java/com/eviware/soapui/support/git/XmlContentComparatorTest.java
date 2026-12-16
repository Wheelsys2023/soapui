/*
 * SoapUI, Copyright (C) 2004-2022 SmartBear Software
 *
 * Licensed under the EUPL, Version 1.1 or - as soon as they will be approved by the European Commission - subsequent
 * versions of the EUPL (the "Licence");
 * You may not use this work except in compliance with the Licence.
 * You may obtain a copy of the Licence at:
 *
 * http://ec.europa.eu/idabc/eupl
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the Licence is
 * distributed on an "AS IS" basis, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the Licence for the specific language governing permissions and limitations
 * under the Licence.
 */

package com.eviware.soapui.support.git;

import org.junit.Test;

import java.io.StringReader;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class XmlContentComparatorTest {
    private static final String PROJECT = "<con:project name=\"P\" soapui-version=\"5.10.1\" xmlns:con=\"urn:c\">"
            + "<con:settings/><con:request><![CDATA[<a>\n  <b/>\n</a>]]></con:request></con:project>";

    @Test
    public void ignoresHowTheFileWasSaved() {
        assertSame(PROJECT, PROJECT);
        assertSame(PROJECT, PROJECT.replace("5.10.1", "5.10.2"));
        assertSame(PROJECT, PROJECT.replace("\n", "\r\n"));
        assertSame(PROJECT, PROJECT.replace("<con:settings/>", "\n  <con:settings/>\n  ") + "\n");
        assertSame("<a x=\"1\" y=\"2\"/>", "<a y=\"2\" x=\"1\"></a>");
    }

    @Test
    public void findsRealChanges() {
        assertDifferent(PROJECT, PROJECT.replace("name=\"P\"", "name=\"Q\""));
        assertDifferent(PROJECT, PROJECT.replace("  <b/>", " <b/>"));
        assertDifferent(PROJECT, PROJECT.replace("<con:settings/>", ""));
        assertDifferent(PROJECT, PROJECT.replace("<con:settings/>", "<con:settings/><con:settings/>"));
        assertDifferent("<a><b/></a>", "<a><b> </b></a>");
        assertDifferent("<a><b soapui-version=\"1\"/></a>", "<a><b soapui-version=\"2\"/></a>");
    }

    @Test
    public void invalidXmlIsAChange() {
        assertDifferent(PROJECT, PROJECT + "<<<<<<<");
        assertDifferent("text", "text");
    }

    private static void assertSame(String first, String second) {
        assertTrue(XmlContentComparator.hasSameContent(new StringReader(first), new StringReader(second)));
    }

    private static void assertDifferent(String first, String second) {
        assertFalse(XmlContentComparator.hasSameContent(new StringReader(first), new StringReader(second)));
    }
}
