package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Validation of the delta (ADR-007 quantity and status; BR-05; ADR-005 strings for numbers). The field checks
 * run before any query, in the order 0, decimals, ±9999; the result check after the lock. Every rejection
 * proves its own reason: the status, the full body, the database unchanged (the group's rows, and the
 * {@code xmin} of the item and the list), and the same request with only that cause removed gives 200.
 */
class ChangeQuantityValidationTest extends ListApiTest {

    static final String ZERO = invalid("delta", "must not be 0");
    static final String DECIMALS = invalid("delta", "must have at most 2 decimal places");
    static final String TOO_LARGE = invalid("delta", "must not make the quantity more than 9999");
    static final String NOT_POSITIVE = invalid("delta", "must not make the quantity 0 or less");

    private int items;

    /** A new item with {@code quantity}; {@code bad} is rejected with {@code expected}; {@code fixed} → 200. */
    void assertRejected(Owner o, String quantity, String bad, String expected, String fixed) throws Exception {
        long item = addedItem(o, "item " + items++);
        setQuantity(item, quantity);
        List<?> before = state(o.group());
        String itemXmin = xmin("items", item);
        String listXmin = xmin("week_lists", o.list());

        MvcResult result = changeQuantity(o, item, bad).andExpect(status().isBadRequest()).andReturn();

        JSONAssert.assertEquals(expected, body(result), true);
        assertThat(state(o.group())).as(bad).isEqualTo(before);
        assertThat(xmin("items", item)).as(bad).isEqualTo(itemXmin);
        assertThat(xmin("week_lists", o.list())).as(bad).isEqualTo(listXmin);
        changeQuantity(o, item, fixed).andExpect(status().isOk());
    }

    @Test
    void br05_deltaZero_inAnyForm_mustNotBe0() throws Exception {
        Owner o = owner("Mom");
        for (String zero : List.of("0", "0.00", "-0", "0e5")) {
            assertRejected(o, "1", deltaJson(zero), ZERO, deltaJson("0.01"));
        }
    }

    @Test
    void br05_deltaDecimals_atMost2() throws Exception {
        Owner o = owner("Mom");
        assertRejected(o, "1", deltaJson("0.001"), DECIMALS, deltaJson("0.01"));
        assertRejected(o, "1", deltaJson("1.005"), DECIMALS, deltaJson("1.05"));
        assertRejected(o, "1", deltaJson("-0.001"), DECIMALS, deltaJson("-0.01"));
    }

    /** ±9999 can never give a valid result: rejected by the field check, before the query. */
    @Test
    void br05_delta9999OrMinus9999_rejectedByTheFieldCheck() throws Exception {
        Owner o = owner("Mom");
        assertRejected(o, "0.01", deltaJson("9999"), TOO_LARGE, deltaJson("9998.99"));
        assertRejected(o, "9999", deltaJson("-9999"), NOT_POSITIVE, deltaJson("-9998.99"));
        assertRejected(o, "0.01", deltaJson("9999.00"), TOO_LARGE, deltaJson("9998.99"));
    }

    /**
     * The sum is never computed for a huge exponent (it would build a billion digits): the field checks are
     * cheap for these values (JDK 21 source, prompts/1e-2-report.md).
     */
    @Test
    void br05_hugeExponents_rejectedQuickly() throws Exception {
        Owner o = owner("Mom");
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            assertRejected(o, "1", deltaJson("1e999999999"), TOO_LARGE, deltaJson("1e2"));
            assertRejected(o, "1", deltaJson("-1e999999999"), NOT_POSITIVE, deltaJson("-1e-2"));
            assertRejected(o, "1", deltaJson("1e-999999999"), DECIMALS, deltaJson("1e-2"));
        });
    }

    /** 9998.99 passes the field check; with quantity 1.00 the result check rejects it. */
    @Test
    void br05_resultCheck_afterTheLock() throws Exception {
        Owner o = owner("Mom");
        assertRejected(o, "1", deltaJson("9998.99"), TOO_LARGE, deltaJson("9998"));
        assertRejected(o, "1", deltaJson("-1"), NOT_POSITIVE, deltaJson("-0.99"));
        assertRejected(o, "1", deltaJson("-1.01"), NOT_POSITIVE, deltaJson("-0.99"));
        assertRejected(o, "9998", deltaJson("1.01"), TOO_LARGE, deltaJson("1"));
    }

    /** ADR-005 and ADR-007: a string, empty string, boolean, missing or null delta → 400 without errors. */
    @Test
    void adr005_deltaStringEmptyBooleanMissingOrNull_400WithoutErrors() throws Exception {
        Owner o = owner("Mom");
        assertRejected(o, "1", "{\"delta\":\"1\"}", BAD_REQUEST, deltaJson("1"));
        assertRejected(o, "1", "{\"delta\":\"\"}", BAD_REQUEST, deltaJson("1"));
        assertRejected(o, "1", "{\"delta\":\" \"}", BAD_REQUEST, deltaJson("1"));
        assertRejected(o, "1", "{\"delta\":true}", BAD_REQUEST, deltaJson("1"));
        assertRejected(o, "1", "{}", BAD_REQUEST, deltaJson("1"));
        assertRejected(o, "1", "{\"delta\":null}", BAD_REQUEST, deltaJson("1"));
        assertRejected(o, "1", "", BAD_REQUEST, deltaJson("1"));
    }

    /** ADR-007 order: the field checks before the membership query, so a non-member gets 400, then 404. */
    @Test
    void adr007_nonMemberInvalidDelta_400_validDelta404() throws Exception {
        Owner o = owner("Mom");
        TestUser outsider = newUser("Outsider");
        long item = addedItem(o, "milk");
        List<?> before = state(o.group());

        MvcResult invalid = changeQuantity(outsider, o.group(), o.list(), item, deltaJson("0"))
                .andExpect(status().isBadRequest()).andReturn();
        JSONAssert.assertEquals(ZERO, body(invalid), true);
        MvcResult valid = changeQuantity(outsider, o.group(), o.list(), item, deltaJson("1"))
                .andExpect(status().isNotFound()).andReturn();
        JSONAssert.assertEquals(NOT_FOUND, body(valid), true);

        assertThat(state(o.group())).isEqualTo(before);
        changeQuantity(o, item, deltaJson("1")).andExpect(status().isOk());
    }
}
