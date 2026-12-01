package test.pipeline;

import mars.simulator.pipeline.PipelineSimulator;

/** Minimal dependency-free test runner smoke test. */
public class BuildSmokeTest {
    public static void main(String[] args) {
        if (PipelineSimulator.class == null) {
            throw new AssertionError("PipelineSimulator could not be loaded");
        }
        System.out.println("BuildSmokeTest: PASS");
    }
}
