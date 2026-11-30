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

import java.io.StringWriter;

import javax.inject.Inject;
import javax.inject.Singleton;
import javax.script.ScriptContext;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineManager;

import org.apache.velocity.VelocityContext;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.script.ScriptContextManager;
import org.xwiki.velocity.VelocityEngine;
import org.xwiki.velocity.VelocityManager;

import com.xpn.xwiki.XWikiContext;

/**
 * Evaluates a resolver's script with {@code docRef} bound: a Velocity script gives its result by setting
 * {@code $approversGroup}, a Groovy script by returning it. Rights, context and timeout are {@link ResolverRunner}'s.
 *
 * @version $Id$
 */
@Component(roles = ResolverScripts.class)
@Singleton
public class ResolverScripts
{
    private static final String DOC_REF = "docRef";

    private static final String APPROVERS_GROUP = "approversGroup";

    @Inject
    private VelocityManager velocityManager;

    @Inject
    private ScriptContextManager scriptContextManager;

    private volatile ScriptEngine groovyEngine;

    /**
     * @param resolver the resolver, in a supported language
     * @param page the page whose approvers group is computed
     * @return what the script gives, unchecked
     * @throws Exception when the script fails
     */
    public Object evaluate(ResolverDefinition resolver, DocumentReference page) throws Exception
    {
        if (ResolverDefinition.GROOVY.equals(resolver.getLanguage())) {
            ScriptEngine engine = getGroovyEngine();
            if (engine == null) {
                throw new IllegalStateException("No Groovy script engine is available");
            }
            ScriptContext scriptContext = this.scriptContextManager.getCurrentScriptContext();
            scriptContext.setAttribute(DOC_REF, page, ScriptContext.ENGINE_SCOPE);
            return engine.eval(resolver.getScript(), scriptContext);
        }
        // A context of its own over the wiki's: what the script sets stays here, and is read back from here.
        VelocityContext context = new VelocityContext(this.velocityManager.getVelocityContext());
        context.put(DOC_REF, page);
        String namespace = "approval-resolver:" + resolver.getSource();
        VelocityEngine engine = this.velocityManager.getVelocityEngine();
        engine.startedUsingMacroNamespace(namespace);
        try {
            if (!engine.evaluate(context, new StringWriter(), namespace, resolver.getScript())) {
                throw new IllegalStateException("The Velocity evaluation failed");
            }
        } finally {
            engine.stoppedUsingMacroNamespace(namespace);
        }
        return context.get(APPROVERS_GROUP);
    }

    /**
     * Sets the engine Groovy resolvers run in; for tests, where no Groovy engine is on the class path.
     *
     * @param engine the engine
     */
    void setGroovyEngine(ScriptEngine engine)
    {
        this.groovyEngine = engine;
    }

    private ScriptEngine getGroovyEngine()
    {
        if (this.groovyEngine == null) {
            // The WAR's own class loader sees the groovy-jsr223 engine; the extension's may not export it.
            this.groovyEngine = new ScriptEngineManager(XWikiContext.class.getClassLoader())
                .getEngineByName(ResolverDefinition.GROOVY);
        }
        return this.groovyEngine;
    }
}
