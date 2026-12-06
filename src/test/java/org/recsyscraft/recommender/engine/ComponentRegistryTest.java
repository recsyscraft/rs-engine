package org.recsyscraft.recommender.engine;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.recsyscraft.recommender.processors.DefaultProcessor;
import org.recsyscraft.recommender.renderers.JsonRenderer;
import org.springframework.beans.BeansException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.util.List;

class ComponentRegistryTest {

    private Processor processor(String name) {
        return new Processor() {

            public String getName() {
                return name;
            }

            public int process(ExecutionContext ctx, Result result) {
                return 0;
            }
        };
    }

    private Renderer renderer(String name) {
        return new Renderer() {

            public String getName() {
                return name;
            }

            public org.recsyscraft.recommender.contracts.ApiResponse render(
                    ExecutionContext ctx, FinalizedResult result) {
                return new JsonRenderer().render(ctx, result);
            }
        };
    }

    @Test
    void registriesRejectDuplicatesAndInvalidNamesForBothExtensionTypes() {
        for (String name : new String[] {"", " ", "..", "bad/name"}) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> new ProcessorFactory(List.of(processor(name))));
            assertThrows(
                    IllegalArgumentException.class,
                    () -> new RenderFactory(List.of(renderer(name))));
        }

        assertThrows(
                IllegalArgumentException.class,
                () -> new ProcessorFactory(List.of(processor(null))));
        assertThrows(
                IllegalArgumentException.class, () -> new RenderFactory(List.of(renderer(null))));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ProcessorFactory(List.of(processor("same"), processor("same"))));
        assertThrows(
                IllegalArgumentException.class,
                () -> new RenderFactory(List.of(renderer("same"), renderer("same"))));
    }

    @Test
    void springCollectsBeanInstancesAndRegistriesAreReadOnly() {
        try (AnnotationConfigApplicationContext context =
                new AnnotationConfigApplicationContext()) {
            context.register(
                    DefaultProcessor.class,
                    JsonRenderer.class,
                    ProcessorFactory.class,
                    RenderFactory.class);
            context.refresh();
            ProcessorFactory processors = context.getBean(ProcessorFactory.class);
            RenderFactory renderers = context.getBean(RenderFactory.class);
            assertSame(
                    context.getBean(DefaultProcessor.class),
                    processors.getProcessor("default_processor"));
            assertSame(context.getBean(JsonRenderer.class), renderers.getRenderer("json_renderer"));
            assertThrows(
                    UnsupportedOperationException.class, () -> processors.getRegistered().clear());
            assertThrows(
                    UnsupportedOperationException.class, () -> renderers.getRegistered().clear());
        }
    }

    @Test
    void registrationConflictsFailSpringStartup() {
        try (AnnotationConfigApplicationContext context =
                new AnnotationConfigApplicationContext()) {
            context.registerBean("first", Processor.class, () -> processor("duplicate"));
            context.registerBean("second", Processor.class, () -> processor("duplicate"));
            context.register(ProcessorFactory.class);
            assertThrows(BeansException.class, context::refresh);
        }

        try (AnnotationConfigApplicationContext context =
                new AnnotationConfigApplicationContext()) {
            context.registerBean("first", Renderer.class, () -> renderer("duplicate"));
            context.registerBean("second", Renderer.class, () -> renderer("duplicate"));
            context.register(RenderFactory.class);
            assertThrows(BeansException.class, context::refresh);
        }
    }
}
