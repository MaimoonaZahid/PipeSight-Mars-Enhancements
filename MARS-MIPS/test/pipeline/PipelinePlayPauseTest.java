package test.pipeline;

import java.io.File;
import java.util.ArrayList;
import javax.swing.Action;
import javax.swing.JButton;

import mars.Globals;
import mars.MIPSprogram;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.PipelineDiagramPanel;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineSchedule;

public class PipelinePlayPauseTest {
    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        Globals.initialize(false);

        PipelineDiagramPanel panel = new PipelineDiagramPanel();
        JButton playButton = panel.getPlayPauseButton();

        // 1. Initial state
        check("Play".equals(playButton.getText()), "Initial button text should be 'Play'");
        check(!panel.isPlaying(), "Initially not playing");

        // 2. Play with no schedule does nothing
        panel.togglePlayback();
        check(!panel.isPlaying(), "Should not play without schedule");
        check("Play".equals(playButton.getText()), "Button text remains 'Play'");

        // 3. Load schedule
        DynamicTraceRecorder.TraceResult straight = record("straight_line.asm", false);
        PipelineConfig clean = new PipelineConfig(PipelineConfig.ForwardingMode.FULL, true,
                PipelineConfig.BranchResolutionStage.EX, PipelineConfig.BranchPolicy.STALL, false, 8);
        PipelineSchedule schedule = PipelineSchedule.build(straight, clean);
        panel.setData(straight, schedule);

        check(!panel.isPlaying(), "Not playing after setData");
        check("Play".equals(playButton.getText()), "Button text is 'Play' after setData");
        check(panel.getSelectedCycle() == 0, "Initial cycle is 0");

        // 4. Toggle playback starts playing
        panel.togglePlayback();
        check(panel.isPlaying(), "Playback should be running");
        check("Pause".equals(playButton.getText()), "Button text should be 'Pause' while running");

        // 5. Toggle playback again pauses
        panel.togglePlayback();
        check(!panel.isPlaying(), "Playback should be stopped");
        check("Play".equals(playButton.getText()), "Button text should be 'Play' when paused");

        // 6. Spacebar action ("playPause") starts playback
        Action spaceAction = panel.getActionMap().get("playPause");
        check(spaceAction != null, "playPause action exists");
        spaceAction.actionPerformed(null);
        check(panel.isPlaying(), "Playback running via spacebar");
        check("Pause".equals(playButton.getText()), "Button text 'Pause' via spacebar");

        // 7. Spacebar action ("playPause") pauses playback
        spaceAction.actionPerformed(null);
        check(!panel.isPlaying(), "Playback paused via spacebar");
        check("Play".equals(playButton.getText()), "Button text 'Play' after spacebar pause");

        // 8. Reaching the end reverts button text to "Play" and stops playback
        panel.setCycle(schedule.totalCycles() - 2);
        panel.startPlayback();
        check(panel.isPlaying(), "Playback running near end");
        check("Pause".equals(playButton.getText()), "Button text is 'Pause'");

        // Advance to last cycle
        panel.setCycle(schedule.totalCycles() - 1);
        panel.stopPlayback(); // simulated finish
        check(!panel.isPlaying(), "Playback stopped at end");
        check("Play".equals(playButton.getText()), "Button text must revert to 'Play' at end");

        // 9. Clicking Play when already at the end rewinds to 0 and plays
        panel.startPlayback();
        check(panel.isPlaying(), "Playback restarted from end");
        check("Pause".equals(playButton.getText()), "Button text is 'Pause' on restart");
        check(panel.getSelectedCycle() == 0, "Cycle should rewind to 0 on startPlayback from end");

        // 10. Step back stops playback and resets text to 'Play'
        Action stepBackAction = panel.getActionMap().get("stepBack");
        stepBackAction.actionPerformed(null);
        check(!panel.isPlaying(), "Playback stopped on step back");
        check("Play".equals(playButton.getText()), "Button text is 'Play' after step back");

        // 11. Reset panel stops playback and sets text to 'Play'
        panel.startPlayback();
        check(panel.isPlaying(), "Playback started before reset");
        panel.reset();
        check(!panel.isPlaying(), "Playback stopped on reset");
        check("Play".equals(playButton.getText()), "Button text is 'Play' on reset");

        System.out.println("PipelinePlayPauseTest: PASS");
    }

    private static DynamicTraceRecorder.TraceResult record(String name, boolean delayed) throws Exception {
        Globals.getSettings().setDelayedBranchingEnabledNonPersistent(delayed);
        MIPSprogram program = new MIPSprogram();
        program.readSource(new File("MARS-MIPS/test/fixtures/" + name).getPath());
        program.tokenize();
        ArrayList programs = new ArrayList(); programs.add(program);
        program.assemble(programs, true);
        return new DynamicTraceRecorder(1000).record(program);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
