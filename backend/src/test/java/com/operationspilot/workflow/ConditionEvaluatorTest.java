package com.operationspilot.workflow;

import com.operationspilot.workflow.model.ConditionRule;
import com.operationspilot.workflow.service.ConditionEvaluator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConditionEvaluatorTest {

    private ConditionEvaluator evaluator;

    @BeforeEach
    void setUp() {
        evaluator = new ConditionEvaluator();
    }

    @Test
    @DisplayName("Evaluates string equality and numeric comparisons accurately")
    void testRuleEvaluation() {
        Map<String, Object> ctx = Map.of(
                "validationStatus", "PASSED",
                "totalAmount", new BigDecimal("5000.00"),
                "currency", "USD"
        );

        assertTrue(evaluator.evaluate(new ConditionRule("validationStatus", ConditionRule.Operator.EQUALS, "PASSED"), ctx));
        assertFalse(evaluator.evaluate(new ConditionRule("validationStatus", ConditionRule.Operator.EQUALS, "FAILED"), ctx));

        assertTrue(evaluator.evaluate(new ConditionRule("totalAmount", ConditionRule.Operator.GREATER_THAN, "1000"), ctx));
        assertFalse(evaluator.evaluate(new ConditionRule("totalAmount", ConditionRule.Operator.GREATER_THAN, "10000"), ctx));

        assertTrue(evaluator.evaluate(new ConditionRule("currency", ConditionRule.Operator.CONTAINS, "US"), ctx));
    }

    @Test
    @DisplayName("Invalid or missing numeric values never satisfy numeric conditions")
    void invalidNumericValuesDoNotPassLessThanChecks() {
        assertFalse(evaluator.evaluate(new ConditionRule("totalAmount", ConditionRule.Operator.LESS_THAN, "5000"), Map.of()));
        assertFalse(evaluator.evaluate(new ConditionRule("totalAmount", ConditionRule.Operator.LESS_THAN, "5000"),
                Map.of("totalAmount", "not-an-amount")));
    }

    @Test
    @DisplayName("Numeric conditions can compare against a context setting")
    void numericRuleResolvesContextReference() {
        Map<String, Object> ctx = Map.of(
                "totalAmount", new BigDecimal("499.99"),
                "approvalThresholdAmount", new BigDecimal("500.00")
        );
        assertTrue(evaluator.evaluate(new ConditionRule("totalAmount", ConditionRule.Operator.LESS_THAN_OR_EQUAL,
                "$approvalThresholdAmount"), ctx));
    }
}
