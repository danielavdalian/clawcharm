package app.clawcharm.lock

/** La conexión normal no consulta esta excepción. El botón A aporta la prueba del enlace actual. */
internal object BoardCallAccess {
    fun allows(enabled: Boolean, locked: Boolean, sit: Sit, authenticated: Boolean) =
        enabled && locked && authenticated && (sit == Sit.CALL || sit == Sit.ANSWER)
}
