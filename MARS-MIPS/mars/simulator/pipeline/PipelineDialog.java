package mars.simulator.pipeline;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.event.*;
import mars.*;

/**
 * Window wrapper around `PipelinePane` providing controls for analysis.
 */
/** @deprecated Use {@link ResearchPipelineDialog}. */
@Deprecated
public class PipelineDialog extends JFrame {
    private PipelinePane pane;
    private JCheckBox forwardingCheckbox;
    private JButton analyzeButton;
    private JButton playButton, stepButton, stopButton, fasterButton, slowerButton;
    private JSpinner speedSpinner;
    private int playDelay = 500;

    public PipelineDialog(Frame owner) {
        super("Pipeline Analyzer");
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        setResizable(true);
        initComponents();
        pack();
        setLocationRelativeTo(owner);
    }

    private void initComponents() {
        pane = new PipelinePane();
        forwardingCheckbox = new JCheckBox("Enable Forwarding", true);
        // animation controls
        final JCheckBox animEnable = new JCheckBox("Animations", true);
        final JSpinner animSpinner = new JSpinner(new SpinnerNumberModel(60, 10, 500, 10));
        animSpinner.setPreferredSize(new Dimension(60, animSpinner.getPreferredSize().height));
        // more animation toggles
        final JCheckBox reducedMotion = new JCheckBox("Reduced Motion", false);
        final JCheckBox animForwarding = new JCheckBox("Animate Forwarding", true);
        final JCheckBox animStalls = new JCheckBox("Animate Stalls", true);
        analyzeButton = new JButton("Analyze");
        analyzeButton.addActionListener(new ActionListener() { public void actionPerformed(ActionEvent e) { analyzeCurrentProgram(); } });

        playButton = new JButton("Play");
        playButton.addActionListener(new ActionListener() { public void actionPerformed(ActionEvent e) { pane.play(playDelay); } });
        stepButton = new JButton("Step");
        stepButton.addActionListener(new ActionListener() { public void actionPerformed(ActionEvent e) { pane.stepNext(); } });
        stopButton = new JButton("Stop");
        stopButton.addActionListener(new ActionListener() { public void actionPerformed(ActionEvent e) { pane.stop(); } });
        fasterButton = new JButton("Faster");
        fasterButton.addActionListener(new ActionListener() { public void actionPerformed(ActionEvent e) { playDelay = Math.max(50, playDelay - 100); } });
        slowerButton = new JButton("Slower");
        slowerButton.addActionListener(new ActionListener() { public void actionPerformed(ActionEvent e) { playDelay = playDelay + 100; } });

        JButton close = new JButton("Close");
        close.addActionListener(new ActionListener() { public void actionPerformed(ActionEvent e) { setVisible(false); } });

        // Reset analyzer button (create early so it can be added to toolbar)
        JButton reset = new JButton("Reset");
        reset.addActionListener(new ActionListener() { public void actionPerformed(ActionEvent e) { pane.reset(); } });

        // Responsive toolbar: left side = essential controls (always visible),
        // right side = extra controls (hidden when window is narrow)
        JPanel controls = new JPanel();
        controls.setLayout(new BoxLayout(controls, BoxLayout.X_AXIS));
        controls.setBackground(new Color(245,245,248));
        JPanel leftPanel = new JPanel();
        leftPanel.setLayout(new BoxLayout(leftPanel, BoxLayout.X_AXIS));
        leftPanel.setOpaque(false);
        final JPanel extrasPanel = new JPanel();
        extrasPanel.setLayout(new BoxLayout(extrasPanel, BoxLayout.X_AXIS));
        extrasPanel.setOpaque(false);
        Toolkit tk = Toolkit.getDefaultToolkit();
        ClassLoader cs = getClass().getClassLoader();
        Font ctrlFont = new Font("SansSerif", Font.PLAIN, 12);
        forwardingCheckbox.setFont(ctrlFont);
        forwardingCheckbox.setToolTipText("Enable data forwarding in analysis (reduces stalls)");
        animEnable.setFont(ctrlFont); animEnable.setToolTipText("Toggle animations on/off");
        animSpinner.setToolTipText("Animation frame delay in milliseconds");
        animForwarding.setFont(ctrlFont); animForwarding.setToolTipText("Animate forwarded data paths");
        animStalls.setFont(ctrlFont); animStalls.setToolTipText("Animate stall indicators");
        reducedMotion.setFont(ctrlFont); reducedMotion.setToolTipText("Reduce motion for accessibility");
        analyzeButton.setFont(ctrlFont);
        playButton.setFont(ctrlFont); stepButton.setFont(ctrlFont); stopButton.setFont(ctrlFont);
        fasterButton.setFont(ctrlFont); slowerButton.setFont(ctrlFont); close.setFont(ctrlFont);
        reset.setFont(ctrlFont);
        // add controls grouped for a professional toolbar look
        // Essentials (left) - always visible
        leftPanel.add(forwardingCheckbox);
        leftPanel.add(Box.createHorizontalStrut(8));
        try {
            analyzeButton.setIcon(new ImageIcon(tk.getImage(cs.getResource(Globals.imagesPath+"Find22.png"))));
            playButton.setIcon(new ImageIcon(tk.getImage(cs.getResource(Globals.imagesPath+"Play22.png"))));
            stepButton.setIcon(new ImageIcon(tk.getImage(cs.getResource(Globals.imagesPath+"StepForward22.png"))));
            stopButton.setIcon(new ImageIcon(tk.getImage(cs.getResource(Globals.imagesPath+"Stop22.png"))));
            fasterButton.setIcon(new ImageIcon(tk.getImage(cs.getResource(Globals.imagesPath+"Next22.png"))));
            slowerButton.setIcon(new ImageIcon(tk.getImage(cs.getResource(Globals.imagesPath+"Previous22.png"))));
        } catch (Exception ex) {
            // fallback: generate simple colored icons
            analyzeButton.setIcon(makeIcon("magnify", new Color(255,200,60), new Color(40,60,80), 18));
            playButton.setIcon(makeIcon("play", new Color(80,220,120), new Color(40,60,80), 18));
            stepButton.setIcon(makeIcon("step", new Color(120,180,255), new Color(40,60,80), 18));
            stopButton.setIcon(makeIcon("stop", new Color(255,100,100), new Color(40,60,80), 18));
            fasterButton.setIcon(makeIcon("next", new Color(200,200,200), new Color(40,60,80), 18));
            slowerButton.setIcon(makeIcon("prev", new Color(200,200,200), new Color(40,60,80), 18));
        }
        // style primary buttons with icons and compact look
        JButton[] prim = new JButton[] { analyzeButton, playButton, stepButton, stopButton, fasterButton, slowerButton };
        for (JButton b : prim) {
            b.setFocusPainted(false);
            b.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(new Color(30,80,140)), BorderFactory.createEmptyBorder(4,6,4,6)));
            b.setBackground(new Color(60,130,200));
            b.setForeground(Color.WHITE);
            b.setOpaque(true);
            b.setToolTipText(b.getText());
            b.setHorizontalTextPosition(SwingConstants.RIGHT);
            // prevent vertical wrapping by capping maximum height
            Dimension pref = b.getPreferredSize();
            b.setMaximumSize(new Dimension(Integer.MAX_VALUE, pref.height));
            b.setAlignmentY(Component.CENTER_ALIGNMENT);
            leftPanel.add(b);
            leftPanel.add(Box.createHorizontalStrut(6));
        }
        leftPanel.add(Box.createHorizontalStrut(12));
        // close as neutral (essential)
        close.setFocusPainted(false);
        close.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(new Color(140,40,40)), BorderFactory.createEmptyBorder(4,6,4,6)));
        close.setBackground(new Color(200,80,80));
        close.setForeground(Color.WHITE);
        close.setOpaque(true);
        leftPanel.add(close);

        // Extras (right) - show when there is room
        reset.setFocusPainted(false);
        reset.setBorder(BorderFactory.createEmptyBorder(6,8,6,8));
        reset.setBackground(new Color(110,110,110));
        reset.setForeground(Color.WHITE);
        reset.setOpaque(true);
        reset.setAlignmentY(Component.CENTER_ALIGNMENT);
        extrasPanel.add(reset);
        extrasPanel.add(Box.createHorizontalStrut(8));
        extrasPanel.add(animEnable);
        animEnable.setAlignmentY(Component.CENTER_ALIGNMENT);
        extrasPanel.add(new JLabel("Anim ms:"));
        extrasPanel.add(animSpinner);
        extrasPanel.add(Box.createHorizontalStrut(8));
        extrasPanel.add(animForwarding);
        animForwarding.setAlignmentY(Component.CENTER_ALIGNMENT);
        extrasPanel.add(animStalls);
        animStalls.setAlignmentY(Component.CENTER_ALIGNMENT);
        extrasPanel.add(Box.createHorizontalStrut(8));
        extrasPanel.add(reducedMotion);
        reducedMotion.setAlignmentY(Component.CENTER_ALIGNMENT);

        // cap panels' heights so BoxLayout won't grow them vertically
        Dimension leftPref = leftPanel.getPreferredSize();
        leftPanel.setMaximumSize(new Dimension(Integer.MAX_VALUE, leftPref.height));
        Dimension extrasPref = extrasPanel.getPreferredSize();
        extrasPanel.setMaximumSize(new Dimension(Integer.MAX_VALUE, extrasPref.height));

        // Ensure `Close` and `REset` buttons are identical size for alignment
        Dimension closePref = close.getPreferredSize();
        Dimension resetPref = reset.getPreferredSize();
        int bw = Math.max(closePref.width, resetPref.width);
        int bh = Math.max(closePref.height, resetPref.height);
        Dimension btnSize = new Dimension(bw, bh);
        close.setPreferredSize(btnSize);
        close.setMaximumSize(btnSize);
        close.setMinimumSize(btnSize);
        reset.setPreferredSize(btnSize);
        reset.setMaximumSize(btnSize);
        reset.setMinimumSize(btnSize);

        // Overflow button (appears when narrow) to merge extras cleanly
        final JButton moreButton = new JButton("More \u25be");
        moreButton.setFocusPainted(false);
        moreButton.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(new Color(30,80,140)), BorderFactory.createEmptyBorder(4,6,4,6)));
        moreButton.setBackground(new Color(90,90,100));
        moreButton.setForeground(Color.WHITE);
        moreButton.setOpaque(true);
        moreButton.setVisible(false);
        leftPanel.add(moreButton);

        controls.add(leftPanel);
        controls.add(Box.createHorizontalGlue());
        controls.add(extrasPanel);

        // Create popup menu for merged extras
        final JPopupMenu morePopup = new JPopupMenu();
        JMenuItem miReset = new JMenuItem("Reset");
        miReset.addActionListener(ae -> reset.doClick());
        morePopup.add(miReset);
        morePopup.addSeparator();
        final JCheckBoxMenuItem miAnimEnable = new JCheckBoxMenuItem("Animations", animEnable.isSelected());
        miAnimEnable.addActionListener(ae -> { animEnable.setSelected(miAnimEnable.isSelected()); animEnable.doClick(); });
        morePopup.add(miAnimEnable);
        final JMenuItem miAnimMs = new JMenuItem("Anim ms: " + animSpinner.getValue());
        miAnimMs.addActionListener(ae -> {
            String s = JOptionPane.showInputDialog(PipelineDialog.this, "Animation ms:", animSpinner.getValue());
            try {
                int v = Integer.parseInt(s);
                animSpinner.setValue(v);
                miAnimMs.setText("Anim ms: " + v);
            } catch (Exception ex) { /* ignore */ }
        });
        morePopup.add(miAnimMs);
        final JCheckBoxMenuItem miAnimForwarding = new JCheckBoxMenuItem("Animate Forwarding", animForwarding.isSelected());
        miAnimForwarding.addActionListener(ae -> { animForwarding.setSelected(miAnimForwarding.isSelected()); animForwarding.doClick(); });
        morePopup.add(miAnimForwarding);
        final JCheckBoxMenuItem miAnimStalls = new JCheckBoxMenuItem("Animate Stalls", animStalls.isSelected());
        miAnimStalls.addActionListener(ae -> { animStalls.setSelected(miAnimStalls.isSelected()); animStalls.doClick(); });
        morePopup.add(miAnimStalls);
        final JCheckBoxMenuItem miReduced = new JCheckBoxMenuItem("Reduced Motion", reducedMotion.isSelected());
        miReduced.addActionListener(ae -> { reducedMotion.setSelected(miReduced.isSelected()); reducedMotion.doClick(); });
        morePopup.add(miReduced);
        moreButton.addActionListener(ae -> {
            miAnimEnable.setState(animEnable.isSelected());
            miAnimForwarding.setState(animForwarding.isSelected());
            miAnimStalls.setState(animStalls.isSelected());
            miReduced.setState(reducedMotion.isSelected());
            miAnimMs.setText("Anim ms: " + animSpinner.getValue());
            morePopup.show(moreButton, 0, moreButton.getHeight());
        });

        // wire animation controls to visual panel
        animEnable.addActionListener(new ActionListener() { public void actionPerformed(ActionEvent e) {
            boolean on = animEnable.isSelected();
            pane.getVisual().setAnimationEnabled(on && !reducedMotion.isSelected());
        }});
        animSpinner.addChangeListener(new javax.swing.event.ChangeListener() { public void stateChanged(javax.swing.event.ChangeEvent e) {
            int val = (Integer)animSpinner.getValue();
            pane.getVisual().setAnimationDelay(val);
        }});
        animForwarding.addActionListener(new ActionListener() { public void actionPerformed(ActionEvent e) {
            pane.getVisual().setAnimateForwarding(animForwarding.isSelected());
        }});
        animStalls.addActionListener(new ActionListener() { public void actionPerformed(ActionEvent e) {
            pane.getVisual().setAnimateStalls(animStalls.isSelected());
        }});
        reducedMotion.addActionListener(new ActionListener() { public void actionPerformed(ActionEvent e) {
            boolean rm = reducedMotion.isSelected();
            pane.getVisual().setReducedMotion(rm);
            // disable main anim toggle when reduced motion is on
            animEnable.setSelected(!rm && animEnable.isSelected());
            animEnable.setEnabled(!rm);
        }});

        // responsive behavior: toggle extras visibility and button sizing
        this.addComponentListener(new java.awt.event.ComponentAdapter() {
            public void componentResized(java.awt.event.ComponentEvent e) {
                int w = PipelineDialog.this.getWidth();
                // threshold where we show extras; below this extras are merged
                boolean showExtras = w >= 680;
                extrasPanel.setVisible(showExtras);
                moreButton.setVisible(!showExtras);
                // scale primary button size for large screens
                boolean largeButtons = w >= 980;
                for (JButton b : prim) {
                    if (largeButtons) {
                        b.setFont(new Font("SansSerif", Font.BOLD, 14));
                        b.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(new Color(30,80,140)), BorderFactory.createEmptyBorder(8,10,8,10)));
                    } else {
                        b.setFont(new Font("SansSerif", Font.PLAIN, 12));
                        b.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(new Color(30,80,140)), BorderFactory.createEmptyBorder(4,6,4,6)));
                    }
                }
                // compact mode: hide some non-essential controls to avoid overflow
                boolean compact = w < 520;
                forwardingCheckbox.setVisible(!compact);
                fasterButton.setVisible(!compact);
                slowerButton.setVisible(!compact);
                // show animation controls only on large screens
                boolean showAnimations = largeButtons;
                animEnable.setVisible(showAnimations);
                animSpinner.setVisible(showAnimations);
                animForwarding.setVisible(showAnimations);
                animStalls.setVisible(showAnimations);
                reducedMotion.setVisible(showAnimations);
                // also hide the "Anim ms:" label when animations hidden
                // the label is anonymous; find and hide via parent children
                for (Component c : extrasPanel.getComponents()) {
                    if (c instanceof JLabel) {
                        JLabel L = (JLabel)c;
                        if ("Anim ms:".equals(L.getText())) L.setVisible(showAnimations);
                    }
                }
                // update overflow menu items visibility
                miAnimEnable.setVisible(showAnimations);
                miAnimMs.setVisible(showAnimations);
                miAnimForwarding.setVisible(showAnimations);
                miAnimStalls.setVisible(showAnimations);
                miReduced.setVisible(showAnimations);
                // Recompute Close/Reset sizes after style changes so they stay identical
                Dimension closeNow = close.getPreferredSize();
                Dimension resetNow = reset.getPreferredSize();
                int bwNow = Math.max(closeNow.width, resetNow.width);
                int bhNow = Math.max(closeNow.height, resetNow.height);
                Dimension btnNow = new Dimension(bwNow, bhNow);
                close.setPreferredSize(btnNow);
                close.setMaximumSize(btnNow);
                close.setMinimumSize(btnNow);
                reset.setPreferredSize(btnNow);
                reset.setMaximumSize(btnNow);
                reset.setMinimumSize(btnNow);
                controls.revalidate();
                controls.repaint();
            }
        });

        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(controls, BorderLayout.NORTH);
        getContentPane().add(pane, BorderLayout.CENTER);
        setPreferredSize(new Dimension(800,520));
    }

    private void analyzeCurrentProgram() {
        if (Globals.program == null) {
            JOptionPane.showMessageDialog(this, "No assembled program available.", "Pipeline Analyzer", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        pane.analyzeAndLoad(Globals.program, forwardingCheckbox.isSelected());
    }

    private ImageIcon makeIcon(String kind, Color fg, Color bg, int s) {
        BufferedImage img = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(bg);
        g.fillRoundRect(0,0,s,s,6,6);
        g.setColor(fg);
        int pad = 4;
        switch(kind) {
            case "play": {
                int[] xs = {pad, pad, s-pad};
                int[] ys = {pad, s-pad, s/2};
                g.fillPolygon(xs, ys, 3);
                break;
            }
            case "stop": {
                g.fillRect(pad, pad, s-2*pad, s-2*pad);
                break;
            }
            case "step": {
                int[] xs = {pad, pad, s-pad-4};
                int[] ys = {pad, s/2, s-pad};
                g.fillPolygon(xs, ys, 3);
                g.fillRect(s-pad-4, pad, 4, s-2*pad);
                break;
            }
            case "next": {
                int[] xs = {pad, pad, s-pad-6};
                int[] ys = {pad, s/2, s-pad};
                g.fillPolygon(xs, ys, 3);
                int[] xs2 = {s/2-pad/2, s/2-pad/2, s-pad};
                int[] ys2 = {pad, s/2, s-pad};
                g.fillPolygon(xs2, ys2, 3);
                break;
            }
            case "prev": {
                int[] xs = {s-pad, s-pad, pad+6};
                int[] ys = {pad, s/2, s-pad};
                g.fillPolygon(xs, ys, 3);
                int[] xs2 = {s/2+pad/2, s/2+pad/2, pad};
                int[] ys2 = {pad, s/2, s-pad};
                g.fillPolygon(xs2, ys2, 3);
                break;
            }
            default: { // magnify
                g.setStroke(new BasicStroke(2f));
                int r = s/3;
                g.drawOval(pad, pad, r, r);
                g.fillRect(pad + r - 2, pad + r - 2, 6, 6);
                break;
            }
        }
        g.dispose();
        return new ImageIcon(img);
    }
}
