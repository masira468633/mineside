package com.masira.mineside.protocol

/** Erreur de protocole (trame invalide, version inconnue, payload tronqué...). */
class ProtocolException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
