package com.edam.modmanager;

public class Output {

    public enum Status {
        SUCCESS, ALREADY_INSTALLED, NOT_INSTALLED, CANCELED
    }

    private final Status status;
    private final String operation;
    private final int nRemoved;
    private final int nSkipped;
    private final int nCopied;
    private final String message;


    public Output(final String operation, final int nRemoved, final int nSkipped,
                  final int nCopied) {
        this.status = Status.SUCCESS;
        this.operation = operation;
        this.nRemoved = nRemoved;
        this.nSkipped = nSkipped;
        this.nCopied = nCopied;
        this.message = "";
    }


    public Output(Status status, final String message) {
        this.status = status;
        this.operation = "";
        this.nRemoved = 0;
        this.nSkipped = 0;
        this.nCopied = 0;
        this.message = message;
    }

    public Status getStatus() {
        return status;
    }


    @Override
    public String toString() {
        if (!message.isEmpty()) {
            return message;
        }
        return operation + ": " +
                "removed " + nRemoved +
                ", skipped " + nSkipped +
                ", copied " + nCopied;
    }
}
