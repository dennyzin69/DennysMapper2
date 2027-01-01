package br.com.dennysmapper.app

import br.com.dennysmapper.drone.DroneState

/** Letra da chave de modo: a SDK chama de P o que no controle é N, e de T o que é C. */
fun modeLetter(d: DroneState): String? = when (val m = d.modeSwitch) {
    null, "UNKNOWN" -> null
    "P" -> "N"
    "T" -> "C"
    else -> m
}

/** O que o drone está fazendo, em poucas palavras. */
fun flightStatus(d: DroneState, auto: AutoStatus): String = when {
    !d.aircraftConnected -> if (d.controllerConnected) "Drone desconectado" else "Conecte o controle"
    auto.phase.active -> auto.step + if (auto.total > 0) " · ${auto.photos}/${auto.total}" else ""
    d.landing -> "Pousando"
    d.goingHome || auto.returning -> "Voltando para casa"
    d.flying == true -> "Em voo"
    d.motorsOn == true -> "Motores ligados"
    d.flying == false -> if (d.homeSet == true) "Pronto para decolar" else "Aguardando o GPS"
    else -> "Conectado"
}
