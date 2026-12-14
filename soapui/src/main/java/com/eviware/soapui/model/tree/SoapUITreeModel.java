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

package com.eviware.soapui.model.tree;

import com.eviware.soapui.model.ModelItem;
import com.eviware.soapui.model.tree.nodes.PropertiesTreeNode;
import com.eviware.soapui.model.tree.nodes.PropertyTreeNode;
import com.eviware.soapui.model.tree.nodes.WorkspaceTreeNode;
import com.eviware.soapui.model.workspace.Workspace;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.swing.event.TreeModelEvent;
import javax.swing.event.TreeModelListener;
import javax.swing.tree.TreeModel;
import javax.swing.tree.TreePath;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The Navigator TreeModel
 *
 * @author Ole.Matzura
 */

public class SoapUITreeModel implements TreeModel {
    private Set<TreeModelListener> listeners = new HashSet<>();
    private SoapUITreeNode workspaceNode;
    private final static Logger logger = LogManager.getLogger(SoapUITreeModel.class);
    private Map<ModelItem, SoapUITreeNode> modelItemMap = new HashMap<>();
    private boolean showProperties = false;

    /**
     * Lower-cased navigator filter text, or null when no filter is active
     */
    private String filterText;
    /**
     * Visible children per node while a filter is active
     */
    private Map<SoapUITreeNode, List<SoapUITreeNode>> filteredChildren = new IdentityHashMap<>();

    public SoapUITreeModel(Workspace workspace) {
        workspaceNode = new WorkspaceTreeNode(workspace, this);
        mapModelItem(workspaceNode);
    }

    public Object getRoot() {
        return workspaceNode;
    }

    public Object getChild(Object parent, int index) {
        SoapUITreeNode treeNode = (SoapUITreeNode) parent;
        if (isFiltered()) {
            List<SoapUITreeNode> children = getFilteredChildren(treeNode);
            return index >= 0 && index < children.size() ? children.get(index) : null;
        }
        return treeNode.getChildNode(index);
    }

    public int getChildCount(Object parent) {
        SoapUITreeNode treeNode = (SoapUITreeNode) parent;
        if (isFiltered()) {
            return getFilteredChildren(treeNode).size();
        }
        return treeNode.getChildCount();
    }

    @Override
    public boolean isLeaf(Object node) {
        SoapUITreeNode treeNode = (SoapUITreeNode) node;
        if (isFiltered()) {
            return treeNode.isLeaf() || getFilteredChildren(treeNode).isEmpty();
        }
        return treeNode.isLeaf();
    }

    @Override
    public void valueForPathChanged(TreePath path, Object newValue) {
        SoapUITreeNode treeNode = (SoapUITreeNode) path.getLastPathComponent();
        if (treeNode.valueChanged(newValue)) {
            // not implemented.. need to expose setName in ModelItem
        }
    }

    @Override
    public int getIndexOfChild(Object parent, Object child) {
        SoapUITreeNode treeNode = (SoapUITreeNode) parent;
        if (isFiltered()) {
            return getFilteredChildren(treeNode).indexOf(child);
        }
        return treeNode.getIndexOfChild(child);
    }

    @Override
    public void addTreeModelListener(TreeModelListener l) {
        listeners.add(l);
    }

    @Override
    public void removeTreeModelListener(TreeModelListener l) {
        listeners.remove(l);
    }

    public void mapModelItem(SoapUITreeNode soapUITreeNode) {
        modelItemMap.put(soapUITreeNode.getModelItem(), soapUITreeNode);
    }

    public void unmapModelItem(ModelItem modelItem) {
        if (modelItemMap.containsKey(modelItem)) {
            modelItemMap.remove(modelItem);
        } else {
            logger.error("Failed to unmap model item [" + modelItem.getName() + "]");
            Thread.dumpStack();
        }
    }

    public void notifyNodesInserted(TreeModelEvent e) {
        Iterator<TreeModelListener> i = listeners.iterator();
        while (i.hasNext()) {
            i.next().treeNodesInserted(e);
        }
    }

    public void notifyNodesRemoved(TreeModelEvent e) {
        Iterator<TreeModelListener> i = listeners.iterator();
        while (i.hasNext()) {
            i.next().treeNodesRemoved(e);
        }
    }

    public void notifyStructureChanged(TreeModelEvent e) {
        if (isFiltered()) {
            // structure changed outside of the filter (reorder, project opened/closed..)
            rebuildFilter(null);
        }
        fireStructureChanged(e);
    }

    private void fireStructureChanged(TreeModelEvent e) {
        Iterator<TreeModelListener> i = listeners.iterator();
        while (i.hasNext()) {
            i.next().treeStructureChanged(e);
        }
    }

    public void notifyNodesChanged(TreeModelEvent e) {
        Iterator<TreeModelListener> i = listeners.iterator();
        while (i.hasNext()) {
            i.next().treeNodesChanged(e);
        }
    }

    public TreePath getPath(SoapUITreeNode treeNode) {
        // SoapUITreeNode treeNode = modelItemMap.get( modelItem );
        // if( treeNode == null )
        // throw new RuntimeException( "Missing mapping for modelItem " +
        // modelItem.getName() );

        List<Object> nodes = new ArrayList<>();
        if (treeNode != null) {
            nodes.add(treeNode);

            treeNode = treeNode.getParentTreeNode();
            while (treeNode != null) {
                nodes.add(0, treeNode);
                treeNode = treeNode.getParentTreeNode();
            }
        }

        return nodes.isEmpty() ? null : new TreePath(nodes.toArray());
    }

    public void notifyNodeChanged(SoapUITreeNode treeNode) {
        SoapUITreeNode parent = treeNode.getParentTreeNode();
        if (parent == null) {
            notifyNodesChanged(new TreeModelEvent(this, new Object[]{treeNode}));
            return;
        }

        if (isFiltered()) {
            int filteredIx = getFilteredChildren(parent).indexOf(treeNode);
            if (filteredIx != -1) {
                notifyNodesChanged(new TreeModelEvent(this, getPath(parent), new int[]{filteredIx},
                        new Object[]{treeNode}));
            }
            return;
        }

        int ix = parent.getIndexOfChild(treeNode);

        if (ix == -1) {
            if ((!(treeNode instanceof PropertyTreeNode) && !(treeNode instanceof PropertiesTreeNode))
                    || isShowProperties()) {
                logger.error("Changed node [" + treeNode + "] not found in parent [" + parent + "]");
            }

            return;
        }

        if (!(treeNode instanceof PropertyTreeNode) || showProperties) {
            notifyNodesChanged(new TreeModelEvent(this, getPath(parent), new int[]{ix},
                    new Object[]{parent.getChildNode(ix)}));
        }
    }

    public void notifyNodeInserted(SoapUITreeNode treeNode) {
        SoapUITreeNode parent = treeNode.getParentTreeNode();
        int ix = parent.getIndexOfChild(treeNode);

        if (ix == -1) {
            logger.error("Inserted node [" + treeNode + "] not found in parent [" + parent + "]");
            return;
        }

        mapModelItem(treeNode);

        if (isFiltered()) {
            refreshFilter(null);
            return;
        }

        if (!(treeNode instanceof PropertyTreeNode) || showProperties) {
            notifyNodesInserted(new TreeModelEvent(this, getPath(parent), new int[]{ix},
                    new Object[]{parent.getChildNode(ix)}));
        }
    }

    public void notifyNodeRemoved(SoapUITreeNode treeNode) {
        notifyNodeRemoved(treeNode, true);
    }

    public void notifyNodeRemoved(SoapUITreeNode treeNode, boolean release) {
        SoapUITreeNode parent = treeNode.getParentTreeNode();
        int ix = parent.getIndexOfChild(treeNode);

        if (ix == -1) {
            logger.error("Removed node [" + treeNode + "] not found in parent [" + parent + "]");
            return;
        }

        if (isFiltered()) {
            refreshFilter(treeNode);
        } else if (!(treeNode instanceof PropertyTreeNode) || showProperties) {
            notifyNodesRemoved(new TreeModelEvent(this, getPath(parent), new int[]{ix},
                    new Object[]{parent.getChildNode(ix)}));
        }

        if (release) {
            treeNode.release();
        }
    }

    public SoapUITreeNode getTreeNode(ModelItem parentItem) {
        return modelItemMap.get(parentItem);
    }

    public TreePath getPath(ModelItem modelItem) {
        return getPath(modelItemMap.get(modelItem));
    }

    public void mapModelItems(List<? extends SoapUITreeNode> treeNodes) {
        Iterator<? extends SoapUITreeNode> iterator = treeNodes.iterator();
        while (iterator.hasNext()) {
            SoapUITreeNode item = iterator.next();
            mapModelItem(item);
        }
    }

    public boolean isShowProperties() {
        return showProperties;
    }

    public void setShowProperties(boolean showProperties) {
        if (this.showProperties != showProperties) {
            this.showProperties = showProperties;
            notifyStructureChanged(new TreeModelEvent(this, getPath(workspaceNode)));
        }
    }

    public boolean isFiltered() {
        return filterText != null;
    }

    public String getFilterText() {
        return filterText;
    }

    /**
     * Filters the tree by node name (case-insensitive substring). A node is shown if its name matches,
     * if any of its descendants matches, or if one of its ancestors matches - so a matching project
     * shows all of its content. Pass null or an empty string to clear the filter.
     */
    public void setFilterText(String text) {
        String newFilter = text == null || text.trim().isEmpty() ? null : text.trim().toLowerCase(Locale.ROOT);
        if (newFilter == null ? filterText == null : newFilter.equals(filterText)) {
            return;
        }

        filterText = newFilter;
        rebuildFilter(null);
        fireStructureChanged(new TreeModelEvent(this, getPath(workspaceNode)));
    }

    private void refreshFilter(SoapUITreeNode excludedNode) {
        rebuildFilter(excludedNode);
        fireStructureChanged(new TreeModelEvent(this, getPath(workspaceNode)));
    }

    private List<SoapUITreeNode> getFilteredChildren(SoapUITreeNode node) {
        List<SoapUITreeNode> children = filteredChildren.get(node);
        return children == null ? Collections.<SoapUITreeNode>emptyList() : children;
    }

    private void rebuildFilter(SoapUITreeNode excludedNode) {
        filteredChildren = new IdentityHashMap<>();
        if (filterText == null) {
            return;
        }

        List<SoapUITreeNode> rootChildren = new ArrayList<>();
        for (int i = 0; i < workspaceNode.getChildCount(); i++) {
            SoapUITreeNode child = workspaceNode.getChildNode(i);
            if (child != null && child != excludedNode && filterNode(child, false, excludedNode)) {
                rootChildren.add(child);
            }
        }
        filteredChildren.put(workspaceNode, rootChildren);
    }

    /**
     * @return true if the node should be visible
     */
    private boolean filterNode(SoapUITreeNode node, boolean ancestorMatches, SoapUITreeNode excludedNode) {
        boolean matches = ancestorMatches || nodeMatches(node);

        List<SoapUITreeNode> visibleChildren = new ArrayList<>();
        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            SoapUITreeNode child = node.getChildNode(i);
            if (child != null && child != excludedNode && filterNode(child, matches, excludedNode)) {
                visibleChildren.add(child);
            }
        }

        boolean visible = matches || !visibleChildren.isEmpty();
        if (visible) {
            filteredChildren.put(node, visibleChildren);
        }
        return visible;
    }

    /**
     * @return true if a filter is active and the name of the given node matches it
     */
    public boolean isFilterMatch(SoapUITreeNode node) {
        return isFiltered() && node != null && nodeMatches(node);
    }

    private boolean nodeMatches(SoapUITreeNode node) {
        String name;
        try {
            name = String.valueOf(node);
        } catch (RuntimeException e) {
            return false;
        }
        return name.toLowerCase(Locale.ROOT).contains(filterText);
    }
}
