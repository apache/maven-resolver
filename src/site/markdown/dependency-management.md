# Dependency Management
<!--
Licensed to the Apache Software Foundation (ASF) under one
or more contributor license agreements.  See the NOTICE file
distributed with this work for additional information
regarding copyright ownership.  The ASF licenses this file
to you under the Apache License, Version 2.0 (the
"License"); you may not use this file except in compliance
with the License.  You may obtain a copy of the License at

    https://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing,
software distributed under the License is distributed on an
"AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
KIND, either express or implied.  See the License for the
specific language governing permissions and limitations
under the License.
-->

Dependency management is a set of rules that changes the attributes of dependencies *while the graph is being
collected*. It is easy to confuse with the two operations that surround it, so start with the distinction:

| Phase | What it does | Where management fits |
| --- | --- | --- |
| Collection | Reads artifact descriptors and builds the *dirty* [dependency graph](dependency-graph.html). | `DependencyManager` applies the rules as nodes enter the graph. |
| Transformation | Detects conflicts and prunes the dirty graph into a resolved graph. | Works with the attributes management already set. |
| Resolution | Downloads the artifact files for the nodes of the resolved graph. | Plays no part in management. |

Management never adds a dependency that no descriptor declares, and it never fetches a file. A rule for an artifact
that is not otherwise present in the graph produces no node. See
[Transitive Dependency Resolution](transitive-dependency-resolution.html) for the full collection and resolution flow.

## What a rule can change

[`DependencyManager`](apidocs/org/eclipse/aether/collection/DependencyManager.html) receives a `Dependency` and returns
a `DependencyManagement` update. The update can override the version, scope, optionality, exclusions and system path.
For Maven repositories, most version and scope rules for a POM's *own* dependencies are already applied by the model
builder when it creates the effective model. The resolver-side manager carries those rules into the rest of the graph:

* It derives a child manager for each node with `deriveChildManager()`.
* It records where each rule was found and applies rules only to nodes at the required depths.

The manager only computes the update. The collector applies it to the dependency and records each changed attribute
in the node's managed bits
([`DependencyNode.getManagedBits()`](apidocs/org/eclipse/aether/graph/DependencyNode.html#getManagedBits())). Graph
transformers read these bits to keep a managed scope or optionality as it is. A managed version has no such
protection: it still takes part in mediation, as described below.

Rules are keyed by group id, artifact id, classifier and extension. When several rules match, the one nearest the root
wins, and a rule declared at the root overrides all others.

## Effect on transitive dependencies

The depth at which a rule is collected and the depth at which it is applied determine whether it reaches transitives.
The implementations in `org.eclipse.aether.util.graph.manager` differ in exactly this respect. Two different depths
are involved, and they are easy to mix up:

* **Node depth** is the position of a node in the dependency graph. The root is at node depth 0, its direct
  dependencies are at node depth 1, their dependencies are at node depth 2, and so on.
* **Manager depth** counts how many times a manager was derived. The factory set on the session is at manager depth 0.
  Collection derives it for the root, which gives the manager at manager depth 1, and each node derives a manager one
  level deeper for its own dependencies.

A manager at manager depth *d* is derived from a node at node depth *d - 1*. It collects the rules that node declares
(if the implementation collects rules at that depth) and manages that node's dependencies, which are at node depth *d*.
In other words, a manager's depth is the node depth of the dependencies it manages. The Javadoc of the implementations
uses manager depths; the table below states them as node depths:

| Implementation | Collects rules from | Applies rules to | Intended use |
| --- | --- | --- | --- |
| [`ClassicDependencyManager`](apidocs/org/eclipse/aether/util/graph/manager/ClassicDependencyManager.html) | the root only; rules declared by direct dependencies and below are ignored, for Maven 2.x compatibility | node depth 2 and below | Maven 2.x compatible behaviour. Ignores exclusions introduced by direct dependencies. |
| [`DefaultDependencyManager`](apidocs/org/eclipse/aether/util/graph/manager/DefaultDependencyManager.html) | every node | node depth 1 and below, including the root's direct dependencies | Aggressive; can override the model builder. Not recommended for Maven. |
| [`TransitiveDependencyManager`](apidocs/org/eclipse/aether/util/graph/manager/TransitiveDependencyManager.html) | every node | node depth 2 and below | Recommended for modern Maven: full transitive management without fighting the model builder. |

With `TransitiveDependencyManager`, version and exclusion rules are collected at any depth, but scope and optional
rules only from the root, to avoid interfering with inheritance.

A version, scope or optional rule declared by a node at node depth *n* is applied from node depth *n + 2*. It is not
applied to that node's own dependencies at node depth *n + 1*, because the model builder already applied it when it
built that node's effective model. With `ClassicDependencyManager` and `TransitiveDependencyManager`, root rules follow
the same pattern: they reach node depth 2 and below, and the root's direct dependencies are left to the model builder.
Only `DefaultDependencyManager` also applies root rules to the root's direct dependencies. With all three, a version
declared in the root's dependency management can change a version that a transitive POM declares for its own
dependency.

## Management and mediation are different

Management supplies the *inputs*; mediation chooses the *winner*. After collection, several nodes with the same group
id, artifact id, classifier and extension may exist. The conflict resolver groups them under one conflict id and the
version selector picks one version — by default the nearest one, with alternatives such as highest available. Changing
a managed version changes which version participates in mediation; it does not bypass mediation. Conversely, a
selection made by the conflict resolver does not rewrite the managed attributes of the losing nodes.

The conflict resolver is configurable; see the
[`ConflictResolver` configuration constants](apidocs/org/eclipse/aether/util/graph/transformer/ConflictResolver.html)
(`CONFIG_PROP_VERBOSE` and `CONFIG_PROP_CONFLICT_RESOLVER_IMPL` in particular), and the
[dependency graph troubleshooting guide](dependency-graph.html#troubleshooting-a-dependency-graph) for how to keep
losing nodes visible in the returned graph.

## Worked example

The root (`com.acme:app`) declares `com.acme:lib:2.0` in its dependency management. Neither `a` nor `b` declares
that artifact directly, but both pull it in transitively:

```
com.acme:app:jar:1.0
+- com.acme:a:jar:1.0 [compile]
|  \- com.acme:lib:jar:1.0 [compile]
\- com.acme:b:jar:1.0 [compile]
   \- com.acme:lib:jar:1.2 [compile]
```

With `TransitiveDependencyManager`, collection applies the root rule to both transitive `lib` nodes. The dirty graph
now contains two nodes for the same conflict id, both carrying version `2.0`:

```
com.acme:app:jar:1.0
+- com.acme:a:jar:1.0 [compile]
|  \- com.acme:lib:jar:2.0 [compile] (version managed from 1.0)
\- com.acme:b:jar:1.0 [compile]
   \- com.acme:lib:jar:2.0 [compile] (version managed from 1.2)
```

This is the output of `DependencyGraphDumper`. It prints the `(version managed from ...)` decorations only when
`DependencyManagerUtils.CONFIG_PROP_VERBOSE` (`aether.dependencyManager.verbose`) is enabled, because that property
makes collection record the pre-management values on the nodes; see the
[dependency graph troubleshooting guide](dependency-graph.html#troubleshooting-a-dependency-graph).

Mediation then sees one version for `com.acme:lib` and keeps the node it encounters first at equal depth. With
`ConflictResolver.CONFIG_PROP_VERBOSE` (`aether.conflictResolver.verbose`) at its default value `NONE`, the conflict
resolver removes the losing node, so the resolved graph is a tree:

```
com.acme:app:jar:1.0
+- com.acme:a:jar:1.0 [compile]
|  \- com.acme:lib:jar:2.0 [compile]
\- com.acme:b:jar:1.0 [compile]
```

`ConflictResolver.CONFIG_PROP_VERBOSE` is a different property from `DependencyManagerUtils.CONFIG_PROP_VERBOSE`. The
dependency manager property only records pre-management values and does not change which nodes the conflict resolver
keeps. With `ConflictResolver.CONFIG_PROP_VERBOSE` set to `STANDARD` or `FULL`, the losing `lib` node under `b` stays
in the graph, marked as a conflict loser, so the result is no longer a tree.

If the two managed versions had differed, mediation would still have to select one. Resolving artifacts then
downloads `a:1.0`, `b:1.0` and `lib:2.0` — never the unmanaged `1.0` or `1.2` files.
