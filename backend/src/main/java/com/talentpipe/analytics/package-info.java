/**
 * Analytics module — read-only figures across a company's hiring.
 *
 * <p>Owns no tables. It reads other modules' tables in SQL, because its
 * answers are aggregates over several of them, and never writes. Rules those
 * modules own (who sees which vacancy, when blind mode hides a name, how a
 * score is computed) are reused, not restated in different terms.</p>
 */
package com.talentpipe.analytics;
