package org.fuin.porelo.agent.impl.agy;

import java.util.List;
import java.util.Map;
import org.fuin.porelo.agent.api.AgentContracts;
import org.fuin.porelo.agent.api.AgentEnd;
import org.fuin.porelo.agent.api.AgentMain;
import org.fuin.porelo.agent.api.AnswerUsage;
import org.fuin.porelo.agent.api.ContainerSetup;
import org.fuin.porelo.agent.api.CredentialExtractor;
import org.fuin.porelo.agent.api.Finder;
import org.fuin.porelo.agent.api.HeadlessCommandBuilder;
import org.fuin.porelo.agent.api.HeadlessFlags;
import org.fuin.porelo.agent.api.ImageLayer;
import org.fuin.porelo.agent.api.LogFormatter;
import org.fuin.porelo.agent.api.RunRequest;
import org.fuin.porelo.agent.api.ToolEvent;
import org.fuin.porelo.agent.api.YamlAgent;
import org.fuin.porelo.agent.wire.UsageReaders;
import org.fuin.porelo.wire.LimitFactors;
import org.fuin.porelo.wire.adapter.AdapterDescription;
import org.jspecify.annotations.Nullable;

/**
 * Antigravity CLI's definition and agent protocol entry point.
 *
 * <p>The command, image layer and headless flags are answered from {@code agy.yaml}. The describe
 * names every function this class answers, since Porelo calls no other.
 */
public final class AgyAgent extends YamlAgent {

    private final LimitFactors limits;

    /** Loads the packaged Antigravity CLI definition, every time limit at its default. */
    public AgyAgent() {
        this(LimitFactors.DEFAULT);
    }

    private AgyAgent(LimitFactors limits) {
        super("agy", UsageReaders.declaration());
        this.limits = limits;
    }

    /** {@inheritDoc} */
    @Override
    public AdapterDescription describe() {
        return AdapterDescription.of(
                "agy",
                List.of(),
                AdapterDescription.Service.of(
                        AgentContracts.AGENT,
                        List.of(AgyCredentialExtractor.OAUTH, "api-key"),
                        "definition",
                        "build-command",
                        "extract-credential",
                        "find",
                        "container-setup",
                        "format-log",
                        "ended",
                        "tool-events",
                        "image-layer",
                        "headless",
                        "read-usage"));
    }

    /** {@inheritDoc} */
    @Override
    public List<String> headlessCommand(RunRequest request) {
        return HeadlessCommandBuilder.build(definition(), request);
    }

    /** {@inheritDoc} */
    @Override
    public AgyAgent withLimits(LimitFactors limits) {
        return new AgyAgent(limits);
    }

    /** {@inheritDoc} */
    @Override
    public ContainerSetup containerSetup() {
        return new AgyContainerSetup(limits);
    }

    /** {@inheritDoc} */
    @Override
    public CredentialExtractor credentialExtractor() {
        return new AgyCredentialExtractor();
    }

    /**
     * Says what Antigravity CLI finds of itself on the host, reading only its token file.
     *
     * @return Finder reading Antigravity CLI's own files.
     */
    @Override
    public Finder finder() {
        return new AgyFindings();
    }

    /** {@inheritDoc} */
    @Override
    public LogFormatter logFormatter() {
        return new AgyJsonFormatter();
    }

    /** {@inheritDoc} */
    @Override
    public @Nullable AgentEnd ended(String line) {
        return AgyJsonFormatter.ended(line);
    }

    /** {@inheritDoc} */
    @Override
    public List<ToolEvent> toolEvents(String line) {
        return AgyToolEvents.read(line);
    }

    /** {@inheritDoc} */
    @Override
    public @Nullable AnswerUsage readUsage(
            String target,
            String request,
            boolean stream,
            List<String> events,
            int status,
            Map<String, String> headers) {
        return UsageReaders.read(target, request, stream, events, status, headers);
    }

    /** {@inheritDoc} */
    @Override
    public ImageLayer imageLayer() {
        return definition().imageLayer();
    }

    /** {@inheritDoc} */
    @Override
    public HeadlessFlags headless() {
        return definition().headless();
    }

    /**
     * Serves the published agent protocol.
     *
     * @param args Protocol mode and its arguments.
     */
    public static void main(String[] args) {
        AgentMain.run(new AgyAgent(), args);
    }
}
