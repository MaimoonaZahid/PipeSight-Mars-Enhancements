package mars.simulator.pipeline;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import mars.MIPSprogram;
import mars.ProcessingException;
import mars.assembler.SourceLine;

/** Bundled teaching programs used by the pipeline analyzer. */
public final class PipelineSamples {
    public static final class Sample {
        public final String name;
        public final String resource;

        private Sample(String name, String resource) {
            this.name = name;
            this.resource = resource;
        }

        @Override public String toString() { return name; }
    }

    private static final List<Sample> SAMPLES = Collections.unmodifiableList(Arrays.asList(
            new Sample("Array sum: load-use loop", "array_sum_loop.asm"),
            new Sample("Array sum: manually reordered", "array_sum_reordered.asm"),
            new Sample("Bubble sort", "bubble_sort.asm"),
            new Sample("Iterative Fibonacci", "iterative_fibonacci.asm"),
            new Sample("Hazard-free baseline", "hazard_free_baseline.asm")));

    private PipelineSamples() { }

    public static List<Sample> all() { return SAMPLES; }

    /** Reads and assembles a bundled sample using MARS's own tokenizer and assembler. */
    public static MIPSprogram assemble(Sample sample) throws IOException, ProcessingException {
        if (sample == null) throw new IllegalArgumentException("sample is required");
        String path = "/mars/simulator/pipeline/samples/" + sample.resource;
        InputStream stream = PipelineSamples.class.getResourceAsStream(path);
        if (stream == null) throw new IOException("Missing pipeline sample resource: " + path);
        ArrayList<SourceLine> lines = new ArrayList<SourceLine>();
        MIPSprogram program = new MIPSprogram();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            int number = 1;
            while ((line = reader.readLine()) != null) lines.add(new SourceLine(line, program, number++));
        }
        program.setSourceLineList(lines);
        program.tokenize();
        ArrayList<MIPSprogram> programs = new ArrayList<MIPSprogram>();
        programs.add(program);
        program.assemble(programs, true);
        return program;
    }
}
