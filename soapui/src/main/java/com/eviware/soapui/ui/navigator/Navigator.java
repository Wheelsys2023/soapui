/*
 * SoapUI, Copyright (C) 2004-2022 SmartBear Software
 *
 * Licensed under the EUPL, Version 1.1 or - as soon as they will be approved by the European Commission - subsequent 
 * versions of the EUPL (the "Licence"); 
 * You may not use this work except in compliance with the Licence. 
 * You may obtain a copy of the Licence at: 
 * 
 * http://ec.europa.eu/idabc/eupl 
 * 
 * Unless required by applicable law or agreed to in writing, software distributed under the Licence is 
 * distributed on an "AS IS" basis, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either 
 * express or implied. See the Licence for the specific language governing permissions and limitations 
 * under the Licence. 
 */

package com.eviware.soapui.ui.navigator;

import com.eviware.soapui.model.ModelItem;
import com.eviware.soapui.model.project.Project;
import com.eviware.soapui.model.tree.SoapUITreeModel;
import com.eviware.soapui.model.tree.SoapUITreeNode;
import com.eviware.soapui.model.tree.SoapUITreeNodeRenderer;
import com.eviware.soapui.model.tree.nodes.ProjectTreeNode;
import com.eviware.soapui.model.workspace.Workspace;
import com.eviware.soapui.support.UISupport;
import com.eviware.soapui.support.action.swing.ActionList;
import com.eviware.soapui.support.action.swing.ActionListBuilder;
import com.eviware.soapui.support.action.swing.ActionSupport;
import com.eviware.soapui.support.components.JXToolBar;
import com.eviware.soapui.support.swing.MenuBuilderHelper;
import com.eviware.soapui.ui.navigator.state.NavigatorNodesExpandStateEngine;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.JTree;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.ToolTipManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import javax.swing.event.TreeSelectionEvent;
import javax.swing.event.TreeModelEvent;
import javax.swing.event.TreeModelListener;
import javax.swing.event.TreeSelectionListener;
import javax.swing.tree.TreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.event.ActionEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The SoapUI navigator tree
 *
 * @author Ole.Matzura
 */

public class Navigator extends JPanel {
    public static final String NAVIGATOR = "navigator";
    private Workspace workspace;
    private JTree mainTree;
    private SoapUITreeModel treeModel;
    private Set<NavigatorListener> listeners = new HashSet<>();
    private NavigatorNodesExpandStateEngine navigatorNodesExpandStateEngine;
    private JTextField searchField;
    private Timer filterTimer;
    private List<TreePath> expandedPathsBeforeFilter;
    private TreePath[] selectionBeforeFilter;
    private boolean expandMatchesPending;


    public Navigator(Workspace workspace) {
        super(new BorderLayout());
        setName(NAVIGATOR);
        this.workspace = workspace;

        buildUI();
    }

    private void buildUI() {
        treeModel = new SoapUITreeModel(workspace);
        mainTree = new NavigatorTree(treeModel);
        navigatorNodesExpandStateEngine = new NavigatorNodesExpandStateEngine();
        navigatorNodesExpandStateEngine.initialize(mainTree);
        mainTree.setRootVisible(true);
        mainTree.setExpandsSelectedPaths(true);
        mainTree.setScrollsOnExpand(true);
        mainTree.setToggleClickCount(0);
        mainTree.addMouseListener(new TreeMouseListener());
        mainTree.addTreeSelectionListener(new InternalTreeSelectionListener());
        mainTree.setCellRenderer(new SoapUITreeNodeRenderer());
        mainTree.setBorder(null);
        mainTree.getSelectionModel().setSelectionMode(TreeSelectionModel.DISCONTIGUOUS_TREE_SELECTION);
        mainTree.addKeyListener(new TreeKeyListener());
        JScrollPane sp = new JScrollPane(mainTree);
        sp.setBorder(BorderFactory.createEmptyBorder());
        add(sp, BorderLayout.CENTER);
        add(buildNorthPanel(), BorderLayout.NORTH);
        treeModel.addTreeModelListener(new FilterTreeModelListener());
        setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));
    }

    private Component buildToolbar() {
        JXToolBar toolbar = UISupport.createSmallToolbar();

        JToggleButton toggleButton = new JToggleButton(new TogglePropertiesAction());
        toggleButton.setToolTipText("Toggles displaying of Test Properties in tree");
        toggleButton.setSize(10, 12);
        toolbar.addFixed(toggleButton);
        toolbar.addGlue();

        return toolbar;
    }

    private Component buildNorthPanel() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(buildToolbar(), BorderLayout.WEST);
        panel.add(buildSearchField(), BorderLayout.CENTER);
        return panel;
    }

    private Component buildSearchField() {
        searchField = new JTextField();
        searchField.setName("navigatorSearchField");
        searchField.setToolTipText("Filter the navigator by name - a matching Project shows all of its content (Esc clears)");
        searchField.putClientProperty("JTextField.placeholderText", "Search...");

        filterTimer = new Timer(250, new AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                applyFilter(searchField.getText());
            }
        });
        filterTimer.setRepeats(false);

        searchField.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) {
                filterTimer.restart();
            }

            public void removeUpdate(DocumentEvent e) {
                filterTimer.restart();
            }

            public void changedUpdate(DocumentEvent e) {
                filterTimer.restart();
            }
        });

        searchField.addKeyListener(new KeyAdapter() {
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ESCAPE) {
                    clearFilter();
                    e.consume();
                } else if (e.getKeyCode() == KeyEvent.VK_ENTER || e.getKeyCode() == KeyEvent.VK_DOWN) {
                    filterTimer.stop();
                    applyFilter(searchField.getText());
                    if (mainTree.getSelectionCount() == 0 && mainTree.getRowCount() > 1) {
                        mainTree.setSelectionRow(1);
                    }
                    mainTree.requestFocusInWindow();
                    e.consume();
                }
            }
        });

        return searchField;
    }

    /**
     * Clears the navigator search filter and restores the tree state from before the search
     */
    public void clearFilter() {
        if (searchField.getText().length() > 0) {
            searchField.setText("");
        }
        filterTimer.stop();
        applyFilter(null);
    }

    public String getFilterText() {
        return treeModel.getFilterText();
    }

    private void applyFilter(String text) {
        boolean wasFiltered = treeModel.isFiltered();
        boolean willBeFiltered = text != null && !text.trim().isEmpty();

        if (!wasFiltered && willBeFiltered) {
            // remember the unfiltered state so that it can be restored when the filter is cleared
            expandedPathsBeforeFilter = new ArrayList<>();
            Enumeration<TreePath> expanded = mainTree.getExpandedDescendants(new TreePath(treeModel.getRoot()));
            while (expanded != null && expanded.hasMoreElements()) {
                expandedPathsBeforeFilter.add(expanded.nextElement());
            }
            selectionBeforeFilter = mainTree.getSelectionPaths();
            navigatorNodesExpandStateEngine.setSuspended(true);
        }

        TreePath[] selection = mainTree.getSelectionPaths();
        treeModel.setFilterText(text);

        if (treeModel.isFiltered()) {
            expandMatches();
            restoreSelection(selection);
        } else if (wasFiltered) {
            if (expandedPathsBeforeFilter != null) {
                for (TreePath path : expandedPathsBeforeFilter) {
                    if (isPathInModel(path)) {
                        mainTree.expandPath(path);
                    }
                }
            }
            // keep what the user selected while searching, otherwise go back to the original selection
            restoreSelection(selection != null && selection.length > 0 ? selection : selectionBeforeFilter);
            TreePath lead = mainTree.getSelectionPath();
            if (lead != null) {
                mainTree.scrollPathToVisible(lead);
            }
            expandedPathsBeforeFilter = null;
            selectionBeforeFilter = null;
            navigatorNodesExpandStateEngine.setSuspended(false);
        }
    }

    private void restoreSelection(TreePath[] paths) {
        if (paths == null) {
            return;
        }
        List<TreePath> valid = new ArrayList<>();
        for (TreePath path : paths) {
            if (isPathInModel(path)) {
                valid.add(path);
            }
        }
        if (!valid.isEmpty()) {
            mainTree.setSelectionPaths(valid.toArray(new TreePath[valid.size()]));
        }
    }

    /**
     * @return true if all nodes of the path are currently part of the (possibly filtered) tree
     */
    private boolean isPathInModel(TreePath path) {
        if (path == null) {
            return false;
        }
        Object[] nodes = path.getPath();
        if (nodes.length == 0 || nodes[0] != treeModel.getRoot()) {
            return false;
        }
        for (int i = 1; i < nodes.length; i++) {
            if (treeModel.getIndexOfChild(nodes[i - 1], nodes[i]) == -1) {
                return false;
            }
        }
        return true;
    }

    /**
     * expands the tree so that every matching node is visible, together with the direct content of the
     * matching nodes. Deeper content of a match stays collapsed but is available in the tree.
     */
    private void expandMatches() {
        if (!treeModel.isFiltered()) {
            return;
        }
        Object root = treeModel.getRoot();
        TreePath rootPath = new TreePath(root);
        mainTree.expandPath(rootPath);
        expandMatches(root, rootPath);
    }

    private void expandMatches(Object node, TreePath path) {
        int count = treeModel.getChildCount(node);
        for (int i = 0; i < count; i++) {
            Object child = treeModel.getChild(node, i);
            TreePath childPath = path.pathByAddingChild(child);
            mainTree.expandPath(childPath);
            if (!treeModel.isFilterMatch((SoapUITreeNode) child)) {
                // visible only because something below it matches
                expandMatches(child, childPath);
            }
        }
    }

    private class FilterTreeModelListener implements TreeModelListener {
        public void treeNodesChanged(TreeModelEvent e) {
        }

        public void treeNodesInserted(TreeModelEvent e) {
        }

        public void treeNodesRemoved(TreeModelEvent e) {
        }

        public void treeStructureChanged(TreeModelEvent e) {
            // JTree collapses nodes on structure changes - re-expand the matches while searching
            if (treeModel.isFiltered() && !expandMatchesPending) {
                expandMatchesPending = true;
                SwingUtilities.invokeLater(new Runnable() {
                    public void run() {
                        expandMatchesPending = false;
                        expandMatches();
                    }
                });
            }
        }
    }

    public Project getCurrentProject() {
        TreePath path = mainTree.getSelectionPath();
        if (path == null) {
            return null;
        }

        Object node = path.getLastPathComponent();
        while (node != null && !(node instanceof ProjectTreeNode)) {
            path = path.getParentPath();
            node = (path == null ? null : path.getLastPathComponent());
        }

        if (node == null) {
            return null;
        }

        return ((ProjectTreeNode) node).getProject();
    }

    public void addNavigatorListener(NavigatorListener listener) {
        listeners.add(listener);
    }

    public void removeNavigatorListener(NavigatorListener listener) {
        listeners.remove(listener);
    }

    public void selectModelItem(ModelItem modelItem) {
        TreePath path = treeModel.getPath(modelItem);
        if (treeModel.isFiltered() && !isPathInModel(path)) {
            // the item is hidden by the search filter
            clearFilter();
        }
        mainTree.setSelectionPath(path);
        mainTree.expandPath(path);
        mainTree.scrollPathToVisible(path);
    }

    /**
     * Repaints the workspace node after its git branch has changed
     */
    public void updateWorkspaceNode() {
        treeModel.notifyNodeChanged((SoapUITreeNode) treeModel.getRoot());
    }

    public TreePath getTreePath(ModelItem modelItem) {
        return treeModel.getPath(modelItem);
    }

    public JTree getMainTree() {
        return mainTree;
    }

    public ModelItem getSelectedItem() {
        TreePath path = mainTree.getSelectionPath();
        if (path == null) {
            return null;
        }

        return ((SoapUITreeNode) path.getLastPathComponent()).getModelItem();
    }

    private final class TreeKeyListener extends KeyAdapter {
        public void keyPressed(KeyEvent e) {
            TreePath selectionPath = mainTree.getSelectionPath();
            if (selectionPath == null || mainTree.getSelectionCount() == 0) {
                return;
            }

            if (mainTree.getSelectionCount() == 1) {
                SoapUITreeNode lastPathComponent = (SoapUITreeNode) selectionPath.getLastPathComponent();
                ActionList actions = lastPathComponent.getActions();
                if (actions != null) {
                    actions.dispatchKeyEvent(e);
                }

                if (!e.isConsumed()) {
                    KeyStroke ks = KeyStroke.getKeyStrokeForEvent(e);
                    if (ks.equals(UISupport.getKeyStroke("alt C"))) {
                        mainTree.collapsePath(selectionPath);
                        e.consume();
                    } else if (ks.equals(UISupport.getKeyStroke("alt E"))) {
                        mainTree.collapsePath(selectionPath);
                        int row = mainTree.getSelectionRows()[0];
                        TreePath nextPath = mainTree.getPathForRow(row + 1);

                        TreePath path = mainTree.getPathForRow(row);
                        while (path != null && !path.equals(nextPath)) {
                            mainTree.expandRow(row);
                            path = mainTree.getPathForRow(++row);
                        }

                        e.consume();
                    }
                }
            } else {
                TreePath[] selectionPaths = mainTree.getSelectionPaths();
                List<ModelItem> targets = new ArrayList<>();
                for (TreePath treePath : selectionPaths) {
                    SoapUITreeNode node = (SoapUITreeNode) treePath.getLastPathComponent();
                    targets.add(node.getModelItem());
                }

                if (targets.size() > 0) {
                    ActionList actions = ActionListBuilder
                            .buildMultiActions(targets.toArray(new ModelItem[targets.size()]));
                    if (actions.getActionCount() > 0) {
                        actions.dispatchKeyEvent(e);
                    }
                }
            }
        }
    }

    public class InternalTreeSelectionListener implements TreeSelectionListener {
        public void valueChanged(TreeSelectionEvent e) {
            Object obj = e.getPath().getLastPathComponent();
            if (obj instanceof SoapUITreeNode) {
                SoapUITreeNode treeNode = (SoapUITreeNode) obj;
                MenuBuilderHelper.buildTreeNodeMenu(treeNode);
                if (!listeners.isEmpty()) {
                    TreePath newPath = e.getNewLeadSelectionPath();
                    NavigatorListener[] array = listeners.toArray(new NavigatorListener[listeners.size()]);
                    for (NavigatorListener listener : array) {
                        listener.nodeSelected(newPath == null ? null : treeNode);

                    }
                }
            }
        }
    }

    public class TreeMouseListener extends MouseAdapter {
        private final class CollapseRowAction extends AbstractAction {
            private final int row;

            public CollapseRowAction(int row) {
                this.row = row;
            }

            public void actionPerformed(ActionEvent e) {
                collapseAll(mainTree.getPathForRow(row));
                mainTree.collapseRow(row);
            }

            private void collapseAll(TreePath tp) {
                if (tp == null) {
                    return;
                }

                Object node = tp.getLastPathComponent();
                TreeModel model = mainTree.getModel();
                if (!model.isLeaf(node)) {
                    mainTree.collapsePath(tp);
                    for (int i = 0; i < model.getChildCount(node); i++) {
                        // for (int i = node.childCount()-4;i>=0;i--){
                        collapseAll(tp.pathByAddingChild(model.getChild(node, i)));
                    }
                    mainTree.collapsePath(tp);
                }
            }
        }

        private final class ExpandRowAction extends AbstractAction {
            private final int row;

            public ExpandRowAction(int row) {
                this.row = row;
            }

            public void actionPerformed(ActionEvent e) {
                mainTree.expandRow(row);
                expandAll(mainTree.getPathForRow(row));
            }

            private void expandAll(TreePath tp) {
                if (tp == null) {
                    return;
                }

                Object node = tp.getLastPathComponent();
                TreeModel model = mainTree.getModel();
                if (!model.isLeaf(node)) {
                    mainTree.expandPath(tp);
                    for (int i = 0; i < model.getChildCount(node); i++) {
                        expandAll(tp.pathByAddingChild(model.getChild(node, i)));
                    }
                }
            }

        }

        private ActionList actions;

        public void mouseClicked(MouseEvent e) {
            if (e.isPopupTrigger()) {
                showPopup(e);
            } else if (e.getClickCount() < 2) {
                return;
            }
            if (mainTree.getSelectionCount() == 1) {
                int row = mainTree.getRowForLocation(e.getX(), e.getY());
                TreePath path = mainTree.getSelectionPath();
                if (path == null && row == -1) {
                    return;
                }

                if (path == null || mainTree.getRowForPath(path) != row) {
                    mainTree.setSelectionRow(row);
                }

                SoapUITreeNode node = (SoapUITreeNode) path.getLastPathComponent();
                actions = node.getActions();
                if (actions != null) {
                    SwingUtilities.invokeLater(new Runnable() {
                        public void run() {
                            if (actions != null) {
                                actions.performDefaultAction(new ActionEvent(mainTree, 0, null));
                                actions = null;
                            }
                        }
                    });
                }
            }
        }

        public void mousePressed(MouseEvent e) {
            if (e.isPopupTrigger()) {
                showPopup(e);
            }
        }

        public void mouseReleased(MouseEvent e) {
            if (e.isPopupTrigger()) {
                showPopup(e);
            }
        }

        private void showToolTipLessPopupMenu(JPopupMenu pm, int x, int y) {
            pm.addPopupMenuListener(new PopupMenuListener() {

                @Override
                public void popupMenuCanceled(PopupMenuEvent e) {
                    ToolTipManager.sharedInstance().setEnabled(true);
                }

                @Override
                public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {
                    ToolTipManager.sharedInstance().setEnabled(true);
                }

                @Override
                public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
                    ToolTipManager.sharedInstance().setEnabled(false);
                }
            });
            pm.show(mainTree, x, y);
        }

        private void showPopup(MouseEvent e) {
            if (mainTree.getSelectionCount() < 2) {
                TreePath path = mainTree.getPathForLocation((int) e.getPoint().getX(), (int) e.getPoint().getY());
                if (path == null) {
                    int row = (int) e.getPoint().getY() / mainTree.getRowHeight();
                    if (row != -1) {
                        JPopupMenu collapsePopup = new JPopupMenu();
                        collapsePopup.add("Collapse").addActionListener(new CollapseRowAction(row));
                        collapsePopup.add("Expand").addActionListener(new ExpandRowAction(row));
                        showToolTipLessPopupMenu(collapsePopup, e.getX(), e.getY());
                    }

                    return;
                }
                SoapUITreeNode node = (SoapUITreeNode) path.getLastPathComponent();

                JPopupMenu popupMenu = node.getPopup();
                if (popupMenu == null) {
                    return;
                }

                mainTree.setSelectionPath(path);

                showToolTipLessPopupMenu(popupMenu, e.getX(), e.getY());
            } else {
                TreePath[] selectionPaths = mainTree.getSelectionPaths();
                List<ModelItem> targets = new ArrayList<>();
                for (TreePath treePath : selectionPaths) {
                    SoapUITreeNode node = (SoapUITreeNode) treePath.getLastPathComponent();
                    targets.add(node.getModelItem());
                }

                if (targets.size() > 0) {
                    ActionList actions = ActionListBuilder
                            .buildMultiActions(targets.toArray(new ModelItem[targets.size()]));
                    if (actions.getActionCount() > 0) {
                        JPopupMenu popup = new JPopupMenu();
                        ActionSupport.addActions(actions, popup);
                        showToolTipLessPopupMenu(popup, e.getX(), e.getY());
                    }
                }
            }
        }
    }

    public boolean isVisible(TreePath path) {
        return mainTree.isVisible(path);
    }

    public boolean isExpanded(TreePath path) {
        return mainTree.isExpanded(path);
    }

    private class TogglePropertiesAction extends AbstractAction {
        public TogglePropertiesAction() {
            putValue(SMALL_ICON, UISupport.createImageIcon("/properties_step.png"));
        }

        public void actionPerformed(ActionEvent e) {
            Enumeration<TreePath> expandedDescendants = mainTree.getExpandedDescendants(getTreePath(workspace));
            TreePath selectionPath = mainTree.getSelectionPath();

            treeModel.setShowProperties(!treeModel.isShowProperties());

            while (expandedDescendants != null && expandedDescendants.hasMoreElements()) {
                mainTree.expandPath(expandedDescendants.nextElement());
            }

            if (selectionPath != null) {
                mainTree.setSelectionPath(selectionPath);
            }
        }
    }
}
