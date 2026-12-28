/*
 * Copyright 2024 - 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package st.orm;

/**
 * Controls how changes are detected and how UPDATE statements are generated for entities.
 *
 * <p>UpdateMode primarily affects <strong>performance</strong>, but it also influences how likely concurrent updates
 * are to overwrite each other. It does not provide a strict correctness guarantee under concurrency. Correctness must
 * be enforced using optimistic locking via a version column.</p>
 *
 * <p>The default update mode is {@link #FIELD}. A different default can be configured via the
 * {@code storm.update.default_mode} property (see {@link StormConfig}). The update mode can also be configured per
 * entity using {@link DynamicUpdate}.</p>
 *
 * <h2>General rules</h2>
 * <ul>
 *   <li>Dirty checking applies to entities read within a transaction context. An entity that was not read in the
 *       transaction is updated in full.</li>
 *   <li>Application of dirty checking is limited to updates performed via the entity repository.</li>
 *   <li>A statement that writes rows by a condition clears the observed state of its entity type, and raw SQL clears
 *       all observed state. An entity read before such a statement is updated in full.</li>
 * </ul>
 *
 * @since 1.7
 */
public enum UpdateMode {

    /**
     * Dirty checking is disabled.
     *
     * <p>All mapped columns are always included in UPDATE statements. No comparisons are performed.</p>
     *
     * <p>This mode provides predictable behavior, optimal batching, and minimal runtime overhead.</p>
     */
    OFF,

    /**
     * Full-row updates with column-level dirty detection.
     *
     * <p>Dirty checking is evaluated per updatable column against the state observed when the entity was read. If no
     * column changes are detected, the UPDATE is skipped entirely. If any column is considered dirty, a full-row UPDATE
     * is issued and all mapped columns are included.</p>
     *
     * <p>Every update has the same statement, so a batch takes one, whatever its entities change. The row always holds
     * the values of one entity, which suits an entity whose columns belong together and that has no version column.
     * The last of two concurrent updates still overwrites the other without an error.</p>
     */
    ENTITY,

    /**
     * Field-level updates with column-level dirty detection.
     *
     * <p>Dirty checking is evaluated per updatable column against the state observed when the entity was read. If no
     * column changes are detected, the UPDATE is skipped entirely. Otherwise the UPDATE statement includes only the
     * columns considered dirty.</p>
     *
     * <p>When two transactions change different columns of a row, both changes are kept. This does not detect
     * conflicting updates: the last change of a column wins, and columns that belong together can end up with one value
     * of each transaction. Optimistic locking is still required to reliably detect conflicting updates.</p>
     *
     * <p>An update of one entity always writes the columns considered dirty. In a batch, the entities that change the
     * same columns share a statement. At most {@code storm.update.max_shapes} combinations of columns, by default five,
     * get a statement of their own. When there are more, the most common combinations keep theirs and the other entities
     * are updated in full by one more statement.</p>
     *
     * <p>This is the default mode.</p>
     */
    FIELD
}
