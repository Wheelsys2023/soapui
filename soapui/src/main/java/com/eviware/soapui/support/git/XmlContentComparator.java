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

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.Reader;
import java.util.Map;
import java.util.TreeMap;

/**
 * Compares project and workspace files without the differences that SoapUI makes by just saving a file: line endings,
 * pretty printing and the version of SoapUI that saved it.
 */
class XmlContentComparator {
    private static final String VERSION_ATTRIBUTE = "soapui-version";

    private XmlContentComparator() {
    }

    /**
     * @return true only if both are well-formed and have the same content
     */
    static boolean hasSameContent(Reader first, Reader second) {
        try {
            XMLInputFactory factory = XMLInputFactory.newInstance();
            factory.setProperty(XMLInputFactory.IS_COALESCING, true);
            factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
            factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            Tokens firstTokens = new Tokens(factory.createXMLStreamReader(first));
            Tokens secondTokens = new Tokens(factory.createXMLStreamReader(second));
            String token;
            do {
                token = firstTokens.next();
                String other = secondTokens.next();
                if (token == null ? other != null : !token.equals(other)) {
                    return false;
                }
            } while (token != null);
            return true;
        } catch (XMLStreamException e) {
            return false;
        }
    }

    private static class Tokens {
        private final XMLStreamReader reader;
        private int depth;
        private boolean afterStart;
        private String pendingWhitespace;

        Tokens(XMLStreamReader reader) {
            this.reader = reader;
        }

        /**
         * @return the next start tag, end tag or text, or null at the end
         */
        String next() throws XMLStreamException {
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    depth++;
                    afterStart = true;
                    pendingWhitespace = null;
                    return startTag();
                } else if (event == XMLStreamConstants.END_ELEMENT) {
                    depth--;
                    // <a> </a> has a value, unlike the indentation between elements
                    String value = afterStart && pendingWhitespace != null ? pendingWhitespace : "";
                    afterStart = false;
                    pendingWhitespace = null;
                    return "end:" + value;
                } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA
                        || event == XMLStreamConstants.SPACE) {
                    if (reader.isWhiteSpace()) {
                        pendingWhitespace = reader.getText();
                    } else {
                        return "text:" + reader.getText();
                    }
                } else if (event == XMLStreamConstants.COMMENT && depth > 0) {
                    return "comment:" + reader.getText();
                }
            }
            return null;
        }

        private String startTag() {
            Map<String, String> attributes = new TreeMap<>();
            for (int i = 0; i < reader.getAttributeCount(); i++) {
                if (depth > 1 || !VERSION_ATTRIBUTE.equals(reader.getAttributeLocalName(i))) {
                    attributes.put(reader.getAttributeName(i).toString(), reader.getAttributeValue(i));
                }
            }
            return "start:" + reader.getName() + attributes;
        }
    }
}
