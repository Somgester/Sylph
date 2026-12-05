package dev.somgester.sylph;

import java.util.List;
import java.util.regex.Pattern;

final class WorkModeExamples {

    private static final Pattern ADDITION = Pattern.compile("add (-?[0-9]{1,9}) and (-?[0-9]{1,9})",
            Pattern.CASE_INSENSITIVE);

    record Step(String code, String explanation) { }

    static final List<Step> MULTIPLICATION = List.of(
            new Step("int price = 12;", "Store the price of one item."),
            new Step("int quantity = 3;", "Store the number of items."),
            new Step("int total = price * quantity;", "Multiply to find the total price."));

    private WorkModeExamples() { }

    static List<Step> respond(String prompt) {
        var addition = ADDITION.matcher(prompt.strip());
        if (!addition.matches()) {
            return List.of();
        }
        int first = Integer.parseInt(addition.group(1));
        int second = Integer.parseInt(addition.group(2));
        return List.of(
                new Step("int first = " + first + ";", "Store the first number."),
                new Step("int second = " + second + ";", "Store the second number."),
                new Step("int total = first + second;",
                        "Add the two numbers. The result is " + (first + second) + "."));
    }
}
