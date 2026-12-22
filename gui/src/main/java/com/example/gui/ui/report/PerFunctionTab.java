package com.example.gui.ui.report;

import com.example.gui.model.FunctionComparison;
import com.example.gui.model.FunctionResult;
import com.example.gui.model.VerificationRun;
import com.example.gui.ui.Theme;
import com.example.gui.ui.Ui;
import com.example.gui.ui.components.StatusBadge;
import com.example.gui.ui.components.TitledGroup;
import java.awt.BorderLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.util.List;
import javax.swing.JLabel;
import javax.swing.JPanel;

/**
 * Per-function Summary tab: for each function, the status line and the five cards of the
 * single-generator report, Plugin and ATL Rules side by side.
 */
final class PerFunctionTab extends JPanel {

    PerFunctionTab(VerificationRun plugin, VerificationRun atl, List<FunctionComparison> rows) {
        super(new BorderLayout());
        setBorder(Ui.padding(12, 12, 12, 12));
        JPanel perFunction = Ui.stack(14);
        for (FunctionComparison c : rows) {
            perFunction.add(block(c, plugin, atl));
        }
        JPanel body = Ui.stack(12, new TitledGroup("Per-function verification summary", perFunction));
        body.setBorder(Ui.padding(0, 0, 0, 6));
        add(Ui.page(body), BorderLayout.CENTER);
    }

    /** The function name ("Different" beside it when the results differ) and the two sides. */
    private static JPanel block(FunctionComparison c, VerificationRun plugin, VerificationRun atl) {
        JLabel name = Ui.bold(c.function());
        name.setFont(Theme.font(Font.BOLD, 13f));
        JPanel title;
        if (c.same()) {
            title = Ui.row(10, name);
        } else {
            StatusBadge different = new StatusBadge("Different", StatusBadge.Kind.WARNING);
            different.setToolTipText(c.difference());
            title = Ui.row(10, name, different);
        }
        JPanel sides = new JPanel(new GridLayout(1, 2, 12, 0));
        sides.setOpaque(false);
        sides.add(side(c.plugin(), plugin));
        sides.add(side(c.atl(), atl));
        return Ui.stack(5, title, sides);
    }

    /** "✓ Plugin (plugin/merged_code.c) · Proved" and the five cards. */
    private static JPanel side(FunctionResult r, VerificationRun run) {
        String label = run.generator().label() + " (" + run.spec().displayPath() + ")";
        if (r == null) {
            return Ui.stack(5, Ui.secondary(label + "  ·  not verified"));
        }
        return Ui.stack(5, ReportSupport.statusTitle(label, r.status()), ReportSupport.cards(r));
    }
}
