package dev.nixoly.nixlib.command;

public sealed interface ArgumentSyntax {

    ArgumentSyntax WORD = new Word();
    ArgumentSyntax ANY = new Any();

    record Word() implements ArgumentSyntax {
    }

    record Any() implements ArgumentSyntax {
    }

    record Whole(int min, int max) implements ArgumentSyntax {
    }

    record Decimal(double min, double max) implements ArgumentSyntax {
    }
}
