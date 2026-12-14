package ua.kpi.comsys.vthreads;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CreditRequestValidatorTest {

    private static CreditRequest request(String taxId, String amount, int term) {
        return new CreditRequest(taxId, amount == null ? null : new BigDecimal(amount), term);
    }

    @Test
    void acceptsValidRequest() {
        assertDoesNotThrow(() -> CreditRequestValidator.validate(request("1234567890", "50000.00", 24)));
    }

    @Test
    void acceptsBoundaryValues() {
        assertDoesNotThrow(() -> CreditRequestValidator.validate(request("0000000000", "1000.00", 1)));
        assertDoesNotThrow(() -> CreditRequestValidator.validate(request("9999999999", "1000000.00", 120)));
    }

    @Test
    void rejectsNullRequest() {
        assertThrows(IllegalArgumentException.class, () -> CreditRequestValidator.validate(null));
    }

    @Test
    void rejectsInvalidTaxId() {
        for (String taxId : new String[] {null, "", "123456789", "12345678901", "12345abcde", " 123456789"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> CreditRequestValidator.validate(request(taxId, "5000.00", 12)),
                    "taxId should be rejected: " + taxId);
        }
    }

    @Test
    void rejectsAmountOutOfRange() {
        for (String amount : new String[] {null, "999.99", "0", "-5000", "1000000.01"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> CreditRequestValidator.validate(request("1234567890", amount, 12)),
                    "amount should be rejected: " + amount);
        }
    }

    @Test
    void rejectsTermOutOfRange() {
        for (int term : new int[] {0, -1, 121}) {
            assertThrows(IllegalArgumentException.class,
                    () -> CreditRequestValidator.validate(request("1234567890", "5000.00", term)),
                    "term should be rejected: " + term);
        }
    }
}
