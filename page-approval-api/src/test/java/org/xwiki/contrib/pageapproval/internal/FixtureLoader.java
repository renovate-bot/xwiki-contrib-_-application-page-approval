/*
 * See the NOTICE file distributed with this work for additional
 * information regarding copyright ownership.
 *
 * This is free software; you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as
 * published by the Free Software Foundation; either version 2.1 of
 * the License, or (at your option) any later version.
 *
 * This software is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this software; if not, write to the Free
 * Software Foundation, Inc., 51 Franklin St, Fifth Floor, Boston, MA
 * 02110-1301 USA, or see the FSF site: http://www.fsf.org.
 */
package org.xwiki.contrib.pageapproval.internal;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.params.provider.Arguments;
import org.xwiki.model.reference.DocumentReference;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Reads the YAML fixtures of {@code src/test/resources/fixtures/}, one case per rule of the workflow.
 * A fixture's {@code input} values fall back to the file's {@code defaults}.
 *
 * @version $Id$
 */
public final class FixtureLoader
{
    private final Map<String, Object> defaults;

    private final List<Map<String, Object>> fixtures;

    @SuppressWarnings("unchecked")
    private FixtureLoader(Map<String, Object> root)
    {
        this.defaults = (Map<String, Object>) root.getOrDefault("defaults", Map.of());
        this.fixtures = (List<Map<String, Object>>) root.get("fixtures");
    }

    public static FixtureLoader load(String name)
    {
        try (InputStream stream = FixtureLoader.class.getResourceAsStream("/fixtures/" + name)) {
            if (stream == null) {
                throw new IllegalStateException("Missing fixture file " + name);
            }
            Map<String, Object> root = new Yaml(new SafeConstructor(new LoaderOptions())).load(stream);
            return new FixtureLoader(root);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read fixture file " + name, e);
        }
    }

    /**
     * @param flow the flow the fixtures exercise
     * @return one argument set per fixture of that flow: its id, then the fixture
     */
    public Stream<Arguments> arguments(String flow)
    {
        List<Arguments> arguments = new ArrayList<>();
        for (Map<String, Object> fixture : this.fixtures) {
            if (flow.equals(fixture.get("flow"))) {
                arguments.add(Arguments.of(fixture.get("id"), fixture));
            }
        }
        if (arguments.isEmpty()) {
            throw new IllegalStateException("No fixture for flow " + flow);
        }
        return arguments.stream();
    }

    /**
     * @param fixture a fixture
     * @param key an input key
     * @return the fixture's input value, else the file default, else {@code null}
     */
    @SuppressWarnings("unchecked")
    public Object input(Map<String, Object> fixture, String key)
    {
        Map<String, Object> input = (Map<String, Object>) fixture.getOrDefault("input", Map.of());
        return input.containsKey(key) ? input.get(key) : this.defaults.get(key);
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> expected(Map<String, Object> fixture)
    {
        return (Map<String, Object>) fixture.get("expected");
    }

    /**
     * @param name a user page name such as {@code XWiki.Alice}
     * @return its reference in the test wiki
     */
    public static DocumentReference user(String name)
    {
        return new DocumentReference("xwiki", "XWiki", name.substring(name.indexOf('.') + 1));
    }

    public static Date date(Object value)
    {
        return value == null ? null : Date.from(Instant.parse(value.toString()));
    }

    /**
     * @param value a {@code history} list of {@code [number, date]} pairs
     * @return the versions, oldest first
     */
    @SuppressWarnings("unchecked")
    public static List<VersionInfo> history(Object value)
    {
        List<VersionInfo> history = new ArrayList<>();
        for (List<Object> entry : (List<List<Object>>) value) {
            history.add(new VersionInfo(entry.get(0).toString(), date(entry.get(1))));
        }
        return history;
    }

    /**
     * @param value an {@code events} list; an event without {@code versionDate} carries its version's date
     * @param history the page's history
     * @return the events, numbered in list order
     */
    @SuppressWarnings("unchecked")
    public static List<ApprovalEvent> events(Object value, List<VersionInfo> history)
    {
        List<ApprovalEvent> events = new ArrayList<>();
        int number = 0;
        for (Map<String, Object> entry : (List<Map<String, Object>>) value) {
            ApprovalAction action = ApprovalAction.fromValue((String) entry.get("action"));
            String version = (String) entry.get("versionNumber");
            Date versionDate = entry.containsKey("versionDate") ? date(entry.get("versionDate"))
                : history.stream().filter(v -> v.getNumber().equals(version)).map(VersionInfo::getDate).findFirst()
                    .orElse(null);
            String user = (String) entry.get("user");
            events.add(ApprovalEvent.builder(action).number(number++).version(version, versionDate)
                .toVersion((String) entry.get("toVersion")).comment((String) entry.get("comment"))
                .user(user == null ? null : user(user)).build());
        }
        return events;
    }
}
