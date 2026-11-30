/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.eclipse.aether.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class ConfigUtilsTest {

    Map<Object, Object> config = new HashMap<>();

    @Test
    void testGetObject_Default() {
        Object val = new Object();
        assertSame(val, ConfigUtils.getObject(config, val, "no-value"));
    }

    @Test
    void testGetObject_AlternativeKeys() {
        Object val = new Object();
        config.put("some-object", val);
        assertSame(val, ConfigUtils.getObject(config, null, "no-object", "some-object"));
    }

    @Test
    void testGetMap_Default() {
        Map<?, ?> val = new HashMap<Object, Object>();
        assertSame(val, ConfigUtils.getMap(config, val, "no-value"));
    }

    @Test
    void testGetMap_AlternativeKeys() {
        Map<?, ?> val = new HashMap<Object, Object>();
        config.put("some-map", val);
        assertSame(val, ConfigUtils.getMap(config, null, "no-object", "some-map"));
    }

    @Test
    void testGetMap_StringConversion() {
        config.put("some-map", "X-Test=value\nAccept=application/json\n");

        Map<?, ?> result = ConfigUtils.getMap(config, null, "some-map");

        assertEquals("value", result.get("X-Test"));
        assertEquals("application/json", result.get("Accept"));
        assertEquals(2, result.size());
    }

    @Test
    void testGetMap_StringConversionEscapesAndComments() {
        config.put("some-map", "X-Test=one\\ttwo\\nthree\n# a comment\nEmpty=\n");

        Map<?, ?> result = ConfigUtils.getMap(config, null, "some-map");

        assertEquals("one\ttwo\nthree", result.get("X-Test"));
        assertEquals("", result.get("Empty"));
        assertEquals(2, result.size());
    }

    @Test
    void testGetMap_StringConversionMalformedUnicodeEscape() {
        config.put("some-map", "X-Test=\\uZZZZ");

        IllegalArgumentException e =
                assertThrows(IllegalArgumentException.class, () -> ConfigUtils.getMap(config, null, "some-map"));
        assertTrue(e.getMessage().contains("some-map"));
    }

    @Test
    void testGetList_Default() {
        List<?> val = new ArrayList<Object>();
        assertSame(val, ConfigUtils.getList(config, val, "no-value"));
    }

    @Test
    void testGetList_AlternativeKeys() {
        List<?> val = new ArrayList<Object>();
        config.put("some-list", val);
        assertSame(val, ConfigUtils.getList(config, null, "no-object", "some-list"));
    }

    @Test
    void testGetList_CollectionConversion() {
        Collection<?> val = Collections.singleton("item");
        config.put("some-collection", val);
        assertEquals(Arrays.asList("item"), ConfigUtils.getList(config, null, "some-collection"));
    }

    @Test
    void testGetString_Default() {
        config.put("no-string", new Object());
        assertEquals("default", ConfigUtils.getString(config, "default", "no-value"));
        assertEquals("default", ConfigUtils.getString(config, "default", "no-string"));
    }

    @Test
    void testGetString_AlternativeKeys() {
        config.put("no-string", new Object());
        config.put("some-string", "passed");
        assertEquals("passed", ConfigUtils.getString(config, "default", "no-string", "some-string"));
    }

    @Test
    void testGetBoolean_Default() {
        config.put("no-boolean", new Object());
        assertTrue(ConfigUtils.getBoolean(config, true, "no-value"));
        assertFalse(ConfigUtils.getBoolean(config, false, "no-value"));
        assertTrue(ConfigUtils.getBoolean(config, true, "no-boolean"));
        assertFalse(ConfigUtils.getBoolean(config, false, "no-boolean"));
    }

    @Test
    void testGetBoolean_AlternativeKeys() {
        config.put("no-boolean", new Object());
        config.put("some-boolean", true);
        assertTrue(ConfigUtils.getBoolean(config, false, "no-boolean", "some-boolean"));
        config.put("some-boolean", false);
        assertFalse(ConfigUtils.getBoolean(config, true, "no-boolean", "some-boolean"));
    }

    @Test
    void testGetBoolean_StringConversion() {
        config.put("some-boolean", "true");
        assertTrue(ConfigUtils.getBoolean(config, false, "some-boolean"));
        config.put("some-boolean", "false");
        assertFalse(ConfigUtils.getBoolean(config, true, "some-boolean"));
    }

    @Test
    void testGetInteger_Default() {
        config.put("no-integer", new Object());
        assertEquals(-17, ConfigUtils.getInteger(config, -17, "no-value"));
        assertEquals(43, ConfigUtils.getInteger(config, 43, "no-integer"));
    }

    @Test
    void testGetInteger_AlternativeKeys() {
        config.put("no-integer", "text");
        config.put("some-integer", 23);
        assertEquals(23, ConfigUtils.getInteger(config, 0, "no-integer", "some-integer"));
    }

    @Test
    void testGetInteger_StringConversion() {
        config.put("some-integer", "-123456");
        assertEquals(-123456, ConfigUtils.getInteger(config, 0, "some-integer"));
    }

    @Test
    void testGetInteger_NumberConversion() {
        config.put("some-number", -123456.789);
        assertEquals(-123456, ConfigUtils.getInteger(config, 0, "some-number"));
    }

    @Test
    void testGetLong_Default() {
        config.put("no-long", new Object());
        assertEquals(-17L, ConfigUtils.getLong(config, -17L, "no-value"));
        assertEquals(43L, ConfigUtils.getLong(config, 43L, "no-long"));
    }

    @Test
    void testGetLong_AlternativeKeys() {
        config.put("no-long", "text");
        config.put("some-long", 23L);
        assertEquals(23L, ConfigUtils.getLong(config, 0, "no-long", "some-long"));
    }

    @Test
    void testGetLong_StringConversion() {
        config.put("some-long", "-123456789012");
        assertEquals(-123456789012L, ConfigUtils.getLong(config, 0, "some-long"));
    }

    @Test
    void testGetLong_NumberConversion() {
        config.put("some-number", -123456789012.789);
        assertEquals(-123456789012L, ConfigUtils.getLong(config, 0, "some-number"));
    }

    @Test
    void testGetFloat_Default() {
        config.put("no-float", new Object());
        assertEquals(-17.1f, ConfigUtils.getFloat(config, -17.1f, "no-value"), 0.01f);
        assertEquals(43.2f, ConfigUtils.getFloat(config, 43.2f, "no-float"), 0.01f);
    }

    @Test
    void testGetFloat_AlternativeKeys() {
        config.put("no-float", "text");
        config.put("some-float", 12.3f);
        assertEquals(12.3f, ConfigUtils.getFloat(config, 0, "no-float", "some-float"), 0.01f);
    }

    @Test
    void testGetFloat_StringConversion() {
        config.put("some-float", "-12.3");
        assertEquals(-12.3f, ConfigUtils.getFloat(config, 0, "some-float"), 0.01f);
        config.put("some-float", "NaN");
        assertTrue(Float.isNaN(ConfigUtils.getFloat(config, 0, "some-float")));
    }

    @Test
    void testGetFloat_NumberConversion() {
        config.put("some-number", -1234f);
        assertEquals(-1234f, ConfigUtils.getFloat(config, 0, "some-number"), 0.1f);
    }

    private enum TestEnum {
        FIRST,
        SECOND
    }

    @Test
    void testGetEnum() {
        config.put("some-enum", TestEnum.SECOND);
        assertEquals(TestEnum.SECOND, ConfigUtils.getEnum(config, TestEnum.class, TestEnum.FIRST, "some-enum"));
    }

    @Test
    void testGetEnum_StringConversion() {
        config.put("some-enum", "SECOND");
        assertEquals(TestEnum.SECOND, ConfigUtils.getEnum(config, TestEnum.class, TestEnum.FIRST, "some-enum"));
        config.put("some-enum", "second");
        assertEquals(TestEnum.SECOND, ConfigUtils.getEnum(config, TestEnum.class, TestEnum.FIRST, "some-enum"));
        config.put("some-enum", "SeCoNd");
        assertEquals(TestEnum.SECOND, ConfigUtils.getEnum(config, TestEnum.class, TestEnum.FIRST, "some-enum"));
    }

    @Test
    void testGetEnum_StringInvalidValue() {
        config.put("some-enum", "third");
        assertThrows(
                IllegalArgumentException.class,
                () -> ConfigUtils.getEnum(config, TestEnum.class, TestEnum.FIRST, "some-enum"));
    }
}
