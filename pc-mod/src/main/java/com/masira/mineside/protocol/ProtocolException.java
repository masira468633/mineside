package com.masira.mineside.protocol;

/** Erreur de protocole (trame invalide, version inconnue, payload tronqué...). */
public class ProtocolException extends RuntimeException {
	public ProtocolException(String message) {
		super(message);
	}

	public ProtocolException(String message, Throwable cause) {
		super(message, cause);
	}
}
