package com.operationspilot.workflow.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.operationspilot.workflow.model.ConditionRule;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Map;
import java.util.function.IntPredicate;

@Service
public class ConditionEvaluator {

    public boolean evaluate(ConditionRule rule, Map<String, Object> context) {
        if (rule == null || rule.getField() == null) {
            return true;
        }

        Object actualValue = resolveField(rule.getField(), context);
        Object targetValue = resolveTarget(rule.getValue(), context);

        switch (rule.getOperator()) {
            case EQUALS:
                return actualValue != null && targetValue != null && actualValue.toString().equalsIgnoreCase(targetValue.toString());
            case NOT_EQUALS:
                return actualValue == null || targetValue == null || !actualValue.toString().equalsIgnoreCase(targetValue.toString());
            case CONTAINS:
                return actualValue != null && targetValue != null
                        && actualValue.toString().toLowerCase().contains(targetValue.toString().toLowerCase());
            case IS_EMPTY:
                return actualValue == null || actualValue.toString().trim().isEmpty();
            case IS_NOT_EMPTY:
                return actualValue != null && !actualValue.toString().trim().isEmpty();
            case GREATER_THAN:
                return compareNumbers(actualValue, targetValue, comparison -> comparison > 0);
            case GREATER_THAN_OR_EQUAL:
                return compareNumbers(actualValue, targetValue, comparison -> comparison >= 0);
            case LESS_THAN:
                return compareNumbers(actualValue, targetValue, comparison -> comparison < 0);
            case LESS_THAN_OR_EQUAL:
                return compareNumbers(actualValue, targetValue, comparison -> comparison <= 0);
            default:
                return false;
        }
    }

    public boolean evaluateAll(JsonNode configNode, Map<String, Object> context) {
        if (configNode != null && configNode.has("rules") && configNode.get("rules").isArray() && !configNode.get("rules").isEmpty()) {
            JsonNode rulesArray = configNode.get("rules");
            for (JsonNode rNode : rulesArray) {
                String field = rNode.path("field").asText("");
                String opStr = rNode.path("operator").asText("EQUALS");
                String val = rNode.path("value").asText("");

                ConditionRule.Operator operator;
                try {
                    operator = ConditionRule.Operator.valueOf(opStr.toUpperCase());
                } catch (Exception e) {
                    operator = ConditionRule.Operator.EQUALS;
                }

                ConditionRule rule = new ConditionRule(field, operator, val);
                if (!evaluate(rule, context)) {
                    return false;
                }
            }
            return true;
        }

        if (configNode != null && configNode.has("expression") && !configNode.get("expression").asText("").isBlank()) {
            return evaluateExpression(configNode.get("expression").asText(), context);
        }

        // Default condition evaluation: check if validation passed
        Object status = context.get("validationStatus");
        return "PASSED".equalsIgnoreCase(String.valueOf(status));
    }

    private boolean evaluateExpression(String expression, Map<String, Object> context) {
        String trimmed = expression.trim();
        String[] operators = {">=", "<=", "!=", "==", ">", "<"};
        for (String opToken : operators) {
            int idx = trimmed.indexOf(opToken);
            if (idx > 0) {
                String field = trimmed.substring(0, idx).trim();
                String value = trimmed.substring(idx + opToken.length()).trim();
                if ((value.startsWith("\"") && value.endsWith("\"")) || (value.startsWith("'") && value.endsWith("'"))) {
                    value = value.substring(1, value.length() - 1);
                }
                ConditionRule.Operator op = switch (opToken) {
                    case ">=" -> ConditionRule.Operator.GREATER_THAN_OR_EQUAL;
                    case "<=" -> ConditionRule.Operator.LESS_THAN_OR_EQUAL;
                    case "!=" -> ConditionRule.Operator.NOT_EQUALS;
                    case ">" -> ConditionRule.Operator.GREATER_THAN;
                    case "<" -> ConditionRule.Operator.LESS_THAN;
                    default -> ConditionRule.Operator.EQUALS;
                };
                return evaluate(new ConditionRule(field, op, value), context);
            }
        }
        return false;
    }

    private Object resolveField(String path, Map<String, Object> context) {
        if (context.containsKey(path)) {
            return context.get(path);
        }
        // Aliases
        if ("validation.status".equalsIgnoreCase(path) || "validationStatus".equalsIgnoreCase(path)) {
            return context.get("validationStatus");
        }
        if ("confidence.average".equalsIgnoreCase(path) || "averageConfidence".equalsIgnoreCase(path)) {
            return context.get("averageConfidence");
        }
        if ("poMatch.outcome".equalsIgnoreCase(path) || "poMatchOutcome".equalsIgnoreCase(path)) {
            return context.get("poMatchOutcome");
        }
        if ("invoice.totalAmount".equalsIgnoreCase(path) || "totalAmount".equalsIgnoreCase(path)) {
            return context.get("totalAmount");
        }
        if ("invoice.subtotal".equalsIgnoreCase(path) || "subtotal".equalsIgnoreCase(path)) {
            return context.get("subtotal");
        }
        if ("invoice.taxAmount".equalsIgnoreCase(path) || "taxAmount".equalsIgnoreCase(path)) {
            return context.get("taxAmount");
        }
        if ("invoice.currency".equalsIgnoreCase(path) || "currency".equalsIgnoreCase(path)) {
            return context.get("currency");
        }
        return context.get(path);
    }

    private boolean compareNumbers(Object actual, Object target, IntPredicate comparison) {
        if (actual == null || target == null) return false;
        try {
            BigDecimal a = new BigDecimal(actual.toString());
            BigDecimal b = new BigDecimal(target.toString().trim());
            return comparison.test(a.compareTo(b));
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private Object resolveTarget(String target, Map<String, Object> context) {
        if (target == null) return null;
        String trimmed = target.trim();
        if (trimmed.startsWith("$") && trimmed.length() > 1) {
            return context.get(trimmed.substring(1));
        }
        return target;
    }
}
