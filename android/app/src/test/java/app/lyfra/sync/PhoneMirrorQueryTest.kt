package app.lyfra.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneMirrorQueryTest {
    @Test fun `plain reads are allowed`() {
        assertNull(PhoneMirror.queryProblem("SELECT * FROM daily_summary WHERE local_date >= ?"))
        assertNull(PhoneMirror.queryProblem("with d as (select 1 as n) select n from d"))
        // "recursive" inside a longer word is just a name.
        assertNull(PhoneMirror.queryProblem("SELECT recursive_count FROM t"))
    }

    @Test fun `anything but one SELECT is refused`() {
        assertEquals("only single SELECT queries", PhoneMirror.queryProblem("DELETE FROM note"))
        assertEquals("only single SELECT queries", PhoneMirror.queryProblem("SELECT 1; SELECT 2"))
        assertEquals("only single SELECT queries", PhoneMirror.queryProblem("selectx"))
    }

    @Test fun `a query that could run for ever is refused`() {
        assertEquals("recursive queries are not allowed", PhoneMirror.queryProblem("WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x+1 FROM c) SELECT count(*) FROM c"))
        assertEquals("recursive queries are not allowed", PhoneMirror.queryProblem("with\nrecursive c(x) as (select 1 union all select x+1 from c) select * from c"))
        assertEquals("recursive queries are not allowed", PhoneMirror.queryProblem("WITH ReCuRsIvE c(x) AS (SELECT 1) SELECT * FROM c"))
    }
}
