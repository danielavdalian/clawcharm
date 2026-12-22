import json,os,io
R=os.path.dirname(os.path.abspath(__file__))+"/project/"
C={'R':'#E2472F','D':'#A62C1B','K':'#10303A','W':'#F7FBFA','P':'#F59A84','T':'#2B8C8C','t':'#1B6466','q':'#8FD0C8','Y':'#E9A23B','O':'#B87417','G':'#8FA3A6','g':'#6B8186'}
LOB=["......D..","RR.R...D.","RR.RR..D.","RRRRR.RRR",".RRR.RRRR","..R.RRRRR","..R.RWWRR","..RRRWKRR","....RRRRR","....RPRRR","....RRRRK","...D.RRRR","..D.DDRRR","...D.RRRR","......DDD",".....RR.R"]
BLOB=["........T",".......qT","........T",".....TTTT","....TTTTT","...TTTTTT","...TTTTTT","..TTWWTTT","..TTWKTTT","..TTTTTTT","..TqqTTTK","..TTTTTTT","..TTTTTTT","...TTTTTT","....TTTTT","....ttt.."]
CAT=["..Y......","..YY.....","..YPY....","..YYYYYYO","..YYYYYYO","..YYYYYYY","..YYWWYYY","..YYWKYYY","..YYYYYYP","..YPYYYKY","...YYYYYY","....YYYYY","...YYYYWW","...YYYYWW","...YYYYYY","...WW.YYY"]
def full(h): return [r+r[::-1] for r in h]
def svg(g,s,label,extra="",cls=""):
    out=[]
    for y,r in enumerate(g):
        x=0
        while x<len(r):
            c=r[x]
            if c=='.': x+=1; continue
            n=1
            while x+n<len(r) and r[x+n]==c: n+=1
            out.append(f'<rect x="{x*s}" y="{y*s}" width="{n*s}" height="{s}" fill="{C[c]}"/>'); x+=n
    w,h=18*s,16*s
    return f'<svg{cls} width="{w}" height="{h}" viewBox="0 0 {w} {h}" shape-rendering="crispEdges" aria-label="{label}"{extra}>{"".join(out)}</svg>'
def mod(g,edits):
    g=[list(r) for r in g]
    for y,x,s in edits:
        for i,c in enumerate(s): g[y][x+i]=c
    return ["".join(r) for r in g]
L=full(LOB)
# ojos: filas 6-7, col 5-6 y 11-12 ; boca fila 10 col 8-9
idle=L
think=mod(L,[(6,5,"WK"),(6,11,"KW"),(7,5,"WW"),(7,11,"WW"),(10,8,"RK")])
work=mod(L,[(6,5,"RR"),(6,11,"RR"),(7,5,"WK"),(7,11,"KW")])
talk=mod(L,[(10,7,"KKKK"),(11,8,"PP")])
err=mod(L,[(6,5,"KR"),(6,11,"RK"),(7,5,"RK"),(7,11,"KR"),(10,7,"KKKK")])
off=[r.translate(str.maketrans("RDP","GgG")) for r in mod(L,[(6,5,"RR"),(6,11,"RR"),(7,5,"KK"),(7,11,"KK")])]

S={}
def slide(i,body,notes,cls="",tr=""):
    S[i]=f'<section id="{i}" lang="es" class="{cls}">\n{body.strip()}\n<aside>{notes}</aside>\n</section>\n'

def phone(cls,bubble):
    return f'''<div class="phone {cls}"><div class="screen">
<div class="bar b1"></div><div class="bar b2"></div><div class="bar b3"></div><div class="tile t1"></div><div class="tile t2"></div><div class="bar b4"></div><div class="bar b5"></div>
{bubble}
<div class="pet">{svg(L,9,"La mascota langosta flotando en el borde de la pantalla")}</div>
</div></div>'''

slide("portada",f'''
<div class="lead"><h1>Una mascota en tu Android que habla con tu OpenClaw</h1>
<p class="sub">Propuesta de infraestructura, seguridad y diseño</p>
<p class="small">22 de diciembre de 2026. Todavía no hay nada construido.</p></div>
{phone("right",'<p class="say me">¿Terminó la copia de seguridad?</p><p class="say it">Sí, hace un rato. Todo en orden.</p>')}
''',"La conversación de la pantalla es un ejemplo inventado.","sea")

slide("resumen",'''
<h2>La propuesta en corto</h2>
<div class="three">
<div class="card"><p class="tag">Infraestructura</p><h3>Del móvil a tu equipo, por una red privada</h3><p class="body">La app se conecta a tu OpenClaw a través de Tailscale. No hace falta abrir puertos a internet ni pasar por un servidor mío.</p></div>
<div class="card"><p class="tag">Seguridad</p><h3>Tu huella y dos llaves</h3><p class="body">Con tu huella, el móvil actúa como propietario. El widget usa otra llave, limitada. Si pierdes el móvil, retiras las dos.</p></div>
<div class="card"><p class="tag">Diseño</p><h3>Mascota, widget y llamadas</h3><p class="body">La langosta flota en el borde y vive en tu pantalla de inicio. Le escribes o la llamas, y su cara te dice qué hace.</p></div>
</div>
<p class="foot-line">La app es una extensión de tu agente: no añade límites ni pide confirmaciones.</p>
''',"Resumen de las tres partes. Cada una se desarrolla en su bloque.","light big")

steps=[("Vive en el borde","La arrastras donde no moleste. Se queda encima de las demás apps."),("La tocas y se abre","Pones la huella y aparece el chat encima de lo que estabas haciendo."),("Le escribes","Tu mensaje llega a OpenClaw y la respuesta aparece mientras se escribe."),("La cierras o la duermes","Un toque fuera la encoge. Desde la notificación la ocultas del todo.")]
slide("uso",f'''
<h2 class="half">Cómo la usarías</h2>
<div class="steps">{"".join(f'<div class="step"><h3>{a}</h3><p class="body">{b}</p></div>' for a,b in steps)}</div>
{phone("right",'<p class="say me">Resúmeme los correos de hoy</p><p class="say it">Dame un momento, los estoy leyendo.</p>')}
''',"Lo que OpenClaw pueda hacer, como leer correos, depende de lo que ya tengas conectado allí. La mascota no añade capacidades nuevas.","light")

slide("viaje",'''
<h2>Cómo viaja un mensaje</h2>
<div class="zone" style="left:128px;top:272px;width:440px;height:500px"><p class="zname">Tu Android</p></div>
<div class="zone" style="left:840px;top:272px;width:952px;height:500px"><p class="zname">El equipo donde corre OpenClaw</p></div>
<div class="node" style="left:168px;top:372px;width:360px"><h3>Mascota</h3><p>Chat y animaciones</p></div>
<div class="node soft" style="left:168px;top:580px;width:360px"><h3>Tailscale</h3><p>Red privada</p></div>
<div class="node soft" style="left:880px;top:580px;width:360px"><h3>Tailscale Serve</h3><p>Entrada solo privada</p></div>
<div class="node hot" style="left:880px;top:372px;width:360px"><h3>Gateway</h3><p>Solo escucha en local</p></div>
<div class="node" style="left:1392px;top:372px;width:360px"><h3>Tu agente</h3><p>Usa tus herramientas</p></div>
<x-connector class="wire" x1="348" y1="516" x2="348" y2="576" head="both"></x-connector>
<x-connector class="wire" x1="532" y1="652" x2="876" y2="652" head="both"></x-connector>
<x-connector class="wire" x1="1060" y1="576" x2="1060" y2="516" head="both"></x-connector>
<x-connector class="wire" x1="1244" y1="444" x2="1388" y2="444" head="both"></x-connector>
<p class="wl" style="left:584px;top:588px;width:240px">Cifrado</p>
<p class="body" style="position:absolute;left:128px;top:812px;width:1640px">El Gateway es la puerta de entrada de OpenClaw. No queda visible en internet: solo pueden llegar los dispositivos de tu red de Tailscale. Tu equipo tiene que estar encendido.</p>
<p class="src">Fuente: docs.openclaw.ai, páginas «remote» y «tailscale»</p>
''',"El agente sigue usando el proveedor de modelo que ya tengas configurado en OpenClaw. Eso no cambia con la mascota.","light")

slide("conexion",'''
<h2>Tres formas de conectarla</h2>
<table class="tb"><tr><th style="width:25%">Opción</th><th style="width:26%">Qué guarda el móvil</th><th style="width:32%">Qué permite</th><th style="width:17%">Trabajo</th></tr>
<tr><td><b>Clave principal</b><br>por HTTP</td><td>La clave de todo tu OpenClaw</td><td>Control total, incluida la administración</td><td>Poco</td></tr>
<tr style="background:#F9D9D1"><td><b>Móvil emparejado</b><br>Recomendada</td><td>Dos llaves propias, que puedes retirar</td><td>Todo, como propietario y con huella. El widget, solo lo básico</td><td>Medio</td></tr>
<tr><td><b>Puente a medida</b><br>otro programa en tu equipo</td><td>Una llave que solo sirve para el puente</td><td>Solo chatear, aunque el agente conserva sus herramientas</td><td>Mucho, y hay que mantenerlo</td></tr></table>
<p class="body gap">Recomiendo emparejar el móvil. La clave principal solo hace falta la primera vez y no se queda guardada en él.</p>
<p class="src">Fuente: docs.openclaw.ai, páginas «openai-http-api», «protocol/auth» y «operator-scopes»</p>
''',"El trabajo es una estimación relativa mía. La llave de propietario pide operator.admin: OpenClaw marca senderIsOwner como verdadero solo con ese permiso, igual en el chat que en la voz. La llave del widget pide operator.read y operator.write. Comprobado en el código de las versiones 2026.12.15, la tuya, y 2026.12.17.","light")

slide("voz",'''
<h2>Tu propio agente, también por voz</h2>
<div class="three">
<div class="card"><p class="num">1</p><h3>Te escucha</h3><p class="body">ElevenLabs pasa tu voz a texto a través de tu Gateway.</p></div>
<div class="card"><p class="num">2</p><h3>Piensa tu agente</h3><p class="body">El texto entra por el chat normal, con tu modelo, tu sesión y tus herramientas.</p></div>
<div class="card"><p class="num">3</p><h3>Te contesta</h3><p class="body">La respuesta suena con tu voz de ElevenLabs, frase a frase para esperar menos.</p></div>
</div>
<div class="note"><h3>Por qué no la voz en directo de OpenAI o Gemini</h3><p class="body">Responde más rápido, pero pone otro modelo a hablar por tu agente. La llamada telefónica también queda fuera, porque exige una dirección pública en internet.</p></div>
<p class="src">Fuente: código de OpenClaw 2026.12.15 y 2026.12.17 (gateway/talk y extensions/elevenlabs)</p>
''',"Técnicamente: talk.session.create en modo transcription, chat.send y talk.speak. OpenClaw devuelve cada audio entero, por eso la app pediría la voz por frases. Para interrumpir, la app para el audio y avisa al agente. La voz pasa por ElevenLabs, que cobra por uso según tu plan.","light")

slide("requisitos",'''
<h2>Qué hace falta en cada lado</h2>
<div class="two">
<div class="card"><p class="tag">En el equipo de OpenClaw</p><ul class="list"><li>Tailscale instalado y con la sesión iniciada</li><li>El Gateway en local, publicado con Tailscale Serve</li><li>ElevenLabs configurado para hablar y escuchar</li><li>Aprobar una vez las dos llaves del móvil</li><li>Seguir encendido</li></ul></div>
<div class="card"><p class="tag">En tu Android</p><ul class="list"><li>Tailscale en la misma red privada</li><li>Instalar la app a mano, sin Google Play</li><li>Permitir que se muestre sobre otras apps</li><li>Quitarle el ahorro de batería si el móvil la cierra</li></ul></div>
</div>
<div class="code"><p class="body">Para aprobar cada llave, en el equipo de OpenClaw:</p><p class="mono">openclaw devices list</p><p class="mono">openclaw devices approve &lt;id de la solicitud&gt;</p></div>
''',"La solicitud de emparejamiento caduca a los 5 minutos según la documentación. No sé todavía si ya usas Tailscale.","light")

slide("limite",'''
<p class="tag lighttag">Seguridad</p>
<h1 class="state">Con tu huella, el móvil tendrá control total de tu OpenClaw</h1>
<p class="sub">Es lo que permite que tu agente conserve todas sus herramientas, por chat y por voz. La app es una extensión suya y no pide confirmaciones. A cambio, el móvil abre también la configuración.</p>
''',"Decidido: permiso de propietario con huella y ninguna confirmación por acción. Si OpenClaw tuviera activada alguna aprobación propia, eso se cambia en OpenClaw, no en la app. La huella la comprueba la app en el móvil; OpenClaw no la exige por su cuenta. La llave limitada del widget también puede usar herramientas, pero no las reservadas al propietario.","coral")

slide("riesgos",'''
<h2>Qué puede salir mal</h2>
<table class="tb"><tr><th style="width:24%">Riesgo</th><th style="width:42%">Cómo lo frenamos</th><th style="width:34%">Qué queda abierto</th></tr>
<tr><td><b>Pierdes el móvil</b></td><td>Huella para el chat y la llamada, llaves protegidas por Android y retirada desde tu equipo</td><td>Las llaves valen hasta que las retires</td></tr>
<tr><td><b>Alguien espía la red</b></td><td>Conexión cifrada y Gateway fuera de internet</td><td>Tu cuenta de Tailscale: actívale el segundo factor</td></tr>
<tr><td><b>Otros ven tus mensajes</b></td><td>El chat se cierra al bloquear y no sale en capturas. El widget oculta el texto</td><td>Quien mire tu pantalla en ese momento</td></tr>
<tr><td><b>El agente hace algo indebido</b></td><td>La app no lo frena: has decidido que actúe sin confirmaciones</td><td>Lo mismo que hoy cuando hablas con tu agente</td></tr></table>
<div class="code slim"><p class="body">Para retirar cada llave:</p><p class="mono">openclaw devices remove &lt;id del dispositivo&gt;</p></div>
''',"El último riesgo incluye los textos maliciosos que el agente pueda leer en una web o un correo. OpenClaw tiene el comando openclaw security audit para revisar la configuración.","light")

slide("permisos",'''
<h2>Qué permisos pediría en Android</h2>
<table class="tb"><tr><th style="width:32%">Permiso</th><th style="width:46%">Para qué</th><th style="width:22%">Cuándo</th></tr>
<tr><td><b>Mostrarse sobre otras apps</b></td><td>Dibujar la mascota y su burbuja</td><td>Al empezar</td></tr>
<tr><td><b>Notificación fija</b></td><td>Mantenerla activa y poder ocultarla</td><td>Al empezar</td></tr>
<tr><td><b>Internet</b></td><td>Hablar con tu OpenClaw y con nadie más</td><td>Automático</td></tr>
<tr><td><b>Huella</b></td><td>Abrir el chat y las llamadas</td><td>Cada vez</td></tr>
<tr><td><b>Micrófono</b></td><td>Las llamadas con el bot</td><td>En la primera llamada</td></tr></table>
<div class="two tight">
<div class="card"><h3>Lo que no pediría</h3><p class="body">Leer tu pantalla, contactos, ubicación, archivos ni cámara.</p></div>
<div class="card"><h3>Dónde puede desaparecer</h3><p class="body">Algunas apps, como las de bancos, pueden ocultar las ventanas flotantes. Es normal.</p></div>
</div>
''',"Desde Android 15 la app debe tener su ventana flotante visible antes de arrancar el servicio en segundo plano. Desde Android 12 una app puede ocultar las ventanas flotantes de otras.","light")

slide("personajes",f'''
<h2>El personaje: la langosta</h2>
<div class="three chars">
<div class="card c">{svg(L,16,"Langosta pixelada de color coral con dos pinzas")}<h3>Langosta</h3><p class="body">Un guiño a OpenClaw. Las pinzas dan mucho juego para los gestos.</p><p class="pill">Elegida</p></div>
<div class="card c">{svg(full(BLOB),16,"Criatura redonda de color verde azulado con una antena")}<h3>Criatura redonda</h3><p class="body">La más sencilla. Se entiende bien incluso en tamaño muy pequeño.</p></div>
<div class="card c">{svg(full(CAT),16,"Gato pixelado de color naranja")}<h3>Gato</h3><p class="body">El más familiar. Dormir y desperezarse le sale natural.</p></div>
</div>
''',"Elegiste la langosta. Son bocetos, no el dibujo final. El personaje se podrá cambiar sin tocar la conexión.","light")

st=[(idle,"Tranquila","Conectada, sin nada que hacer"),(think,"Pensando","Tu mensaje llegó y el agente trabaja"),(work,"Usando una herramienta","Busca, lee o ejecuta algo"),(talk,"Respondiendo","La respuesta está llegando"),(err,"Algo falló","Tócala para ver el motivo"),(off,"Sin conexión","Tu equipo o la red no responden")]
slide("estados",f'''
<h2>Qué te cuenta con la cara</h2>
<div class="six">{"".join(f'<div class="stt">{svg(g,9,"Langosta: "+a.lower())}<div class="stx"><h3>{a}</h3><p class="body">{b}</p></div><x-icon class="ic" name="{ic}"></x-icon></div>' for (g,a,b),ic in zip(st,["CheckCircle","Clock","Wrench","Chat","Warning","Cloud"]))}</div>
<p class="body gap">Cada estado lleva también su nombre en la burbuja, para no depender solo del dibujo. Las animaciones serán breves y se quedará quieta cuando no pase nada.</p>
''',"OpenClaw avisa en directo de la respuesta, los errores y el uso de herramientas. El estado Pensando no tiene un aviso propio: se deduce de que hay una tarea en marcha.","light")

ws=[("Ver su estado","En grande con botones, o en pequeño solo con la cara. Si Android cierra la app, puede tardar en ponerse al día."),("Pedir con un toque","Consultas frecuentes sin huella. Usan la llave limitada, sin permiso de propietario."),("Escribir o llamar","Android no permite teclear dentro de un widget. Estos botones abren el chat o la llamada, con huella.")]
slide("widget",f'''
<h2>El widget de la pantalla de inicio</h2>
<div class="wd">
<div class="wall"><div class="wg wide"><div class="wtop">{svg(L,9,"Langosta tranquila en el widget grande")}<div class="stx"><h3>Tranquila</h3><p class="body">Respuesta nueva. Toca para leerla.</p></div></div><div class="wbt"><p class="btn dark">Escribir</p><p class="btn dark">Llamar</p><p class="btn">Resumen del día</p></div></div>
<div class="wrow"><div class="wg small2">{svg(work,9,"Langosta usando una herramienta en el widget pequeño")}<h3>Trabajando</h3></div><p class="body cap">Por privacidad, el texto de las respuestas no se ve, salvo que lo actives.</p></div></div>
<div class="steps wst">{"".join(f'<div class="step"><h3>{a}</h3><p class="body">{b}</p></div>' for a,b in ws)}</div>
</div>
<p class="src">Fuente sobre gestos y actualización: developer.android.com, «App widgets overview» y «Create an advanced widget»</p>
''',"Las actualizaciones periódicas que hace Android por su cuenta tienen un mínimo de 30 minutos. Con la app activa, es ella quien actualiza el widget cuando cambia algo. Los botones y textos del dibujo son ejemplos.","light")

cs=[("Empieza desde donde estés","Botón de llamar en la mascota, el chat y el widget. Pones la huella y empieza."),("Hablas y te contesta","La cara indica si escucha, piensa o habla. La conversación queda escrita en el chat."),("La minimizas y sigues","La langosta vuelve al borde y la llamada continúa. Al colgar, el micrófono se cierra."),("También puede llamarte él","Tu agente avisa a la app y suena. Con el móvil en reposo, puede llegar tarde.")]
slide("llamada",f'''
<h2 class="half">La llamada con el bot</h2>
<div class="steps">{"".join(f'<div class="step"><h3>{a}</h3><p class="body">{b}</p></div>' for a,b in cs)}</div>
<div class="phone"><div class="screen call">
<p class="cname">Langosta</p><p class="ctime">00:42</p>
<div class="cpet">{svg(idle,15,"La langosta escuchando durante una llamada")}</div>
<p class="cstate">Escuchando</p>
<p class="cbtn cmute">Silenciar</p><p class="cbtn chang">Colgar</p>
</div></div>
''',"Android exige una pantalla visible para abrir el micrófono, con algunas excepciones como tocar un widget. Por eso la llamada abre primero su pantalla y después se puede minimizar. La integración con auriculares Bluetooth se haría con la librería Telecom de Android. Para que el agente llame, la app se empareja también como nodo y convierte el aviso system.notify en una llamada entrante. Android corta la red a las apps con el móvil en reposo; quitar el ahorro de batería ayuda.","light")

ph=[("1","Maqueta","Mascota, chat, widget y pantalla de llamada, todo simulado. Sin tocar tu OpenClaw.","Decides si te gusta en pantalla"),("2","Conexión","Emparejar el móvil, chatear en directo y activar los botones del widget.","Hablas con tu agente de verdad"),("3","Llamada","Hablar con tu agente usando ElevenLabs. Después, que también pueda llamarte.","Llamas a tu agente")]
slide("fases",f'''
<h2>Cómo lo haría, por fases</h2>
<div class="three">{"".join(f'<div class="card"><p class="num">{n}</p><h3>{a}</h3><p class="body">{b}</p><p class="res">{c}</p></div>' for n,a,b,c in ph)}</div>
<div class="note"><h3>Por comprobar con una prueba real</h3><p class="body">Emparejar con permiso de propietario, transcribir con ElevenLabs y avisar al móvil. El código de tu versión, la 2026.12.15, lo permite, pero aún no lo he probado con tu instalación.</p></div>
''',"Más adelante podrían añadirse otros personajes. La versión actual del protocolo que documenta OpenClaw es la 4.","light")

dq=[("Tu agente, sin confirmaciones","La app es una extensión suya, con permiso de propietario.","Decidido",""),("Huella al abrir","Para el chat y la llamada. No la pide en cada acción.","Decidido",""),("Voz con ElevenLabs","Tu agente piensa y ElevenLabs escucha y habla.","Decidido",""),("¿Usas ya Tailscale?","En el equipo de OpenClaw y en el móvil.","Falta saberlo","Recomiendo usarlo en los dos")]
slide("decisiones",f'''
<h2>Lo decidido y lo que falta</h2>
<div class="qs">{"".join(f'<div class="q"><div class="ql"><h3>{a}</h3><p class="body">{b}</p></div><div class="qr"><p class="ans">{c}</p>'+(f'<p class="body">{d}</p>' if d else '')+'</div></div>' for a,b,c,d in dq)}</div>
<p class="foot-line">La maqueta no depende de Tailscale. No la empezaré hasta que me lo digas.</p>
''',"Tu OpenClaw es la versión 2026.12.15 y sirve para este diseño. También están decididos la langosta y el widget.","sea2")

css='''
:root{--ink:#10303A;--mid:#3D5A62;--pale:#EAF3F2;--mist:#CFE3E1;--coral:#E2472F;--deep:#A62C1B;--white:#F9FCFB}
body{font-family:'DM Sans',Arial,sans-serif;color:var(--ink)}
section{padding:128px;background:var(--pale);display:flex;flex-direction:column}
.sea,.sea2{background:var(--mist)}
.coral{background:#A62C1B;color:var(--white);justify-content:center}
h1,h2{font-family:'Jersey 10','Trebuchet MS',sans-serif}
h1{font-size:144px;font-weight:400;line-height:.92}
h2{font-size:100px;font-weight:400;line-height:1;margin-bottom:44px}
h3{font-size:38px;font-weight:700;line-height:1.2}
.sub{font-size:40px;line-height:1.35}
.body{font-size:32px;line-height:1.4;color:var(--mid)}
.small{font-size:30px;color:var(--mid)}
.tag{font-size:26px;font-weight:700;color:var(--deep)}
.lead{position:absolute;left:128px;top:250px;width:1060px;display:flex;flex-direction:column;gap:36px}
.three{display:flex;gap:32px;align-items:stretch}
.three .card{flex:1}
.two{display:flex;gap:32px;align-items:stretch}
.two .card{flex:1}
.tight{margin-top:32px}
.card{background:var(--white);border-radius:12px;padding:40px;display:flex;flex-direction:column;gap:20px;box-sizing:border-box}
.foot-line{font-size:34px;font-weight:700;margin-top:44px}
.big .body{font-size:36px}
.big .card{padding:48px 44px;gap:28px}
.big h3{font-size:44px}
.ic{width:56px;height:56px;color:#A62C1B}
.node h3{font-size:34px}
.half{width:1060px}
.steps{display:flex;flex-direction:column;gap:32px;width:1000px}
.step{display:flex;flex-direction:column;gap:8px;border-left:8px solid #E2472F;padding-left:32px}
.phone{position:absolute;left:1336px;top:120px;width:420px;height:840px;background:#10303A;border-radius:56px;padding:20px;box-sizing:border-box}
.screen{position:relative;width:380px;height:800px;background:#F9FCFB;border-radius:38px;overflow:hidden}
.bar{position:absolute;height:18px;border-radius:9px;background:#CFE3E1;left:32px}
.b1{top:64px;width:180px;background:#A9C6C5}.b2{top:104px;width:300px}.b3{top:136px;width:250px}.b4{top:700px;width:180px}.b5{top:732px;width:150px}
.tile{position:absolute;top:184px;width:148px;height:120px;border-radius:14px;background:#DDECEA}
.t1{left:32px}.t2{left:200px}
.say{position:absolute;box-sizing:border-box;font-size:26px;line-height:1.25;padding:16px 20px;border-radius:18px;margin:0}
.me{left:92px;top:340px;width:264px;background:#10303A;color:#F9FCFB}
.it{left:24px;top:456px;width:264px;background:#F9D9D1;color:#10303A}
.pet{position:absolute;left:206px;top:620px;width:162px;height:144px}
.call{background:#10303A}
.call p{position:absolute;left:0;width:380px;text-align:center;margin:0}
.call .cname{top:96px;font-size:40px;font-weight:700;color:#F9FCFB}
.call .ctime{top:152px;font-size:28px;color:#CFE3E1}
.cpet{position:absolute;left:55px;top:240px;width:270px;height:240px}
.call .cstate{top:520px;font-size:32px;font-weight:700;color:#F59A84}
.call .cbtn{top:660px;width:156px;box-sizing:border-box;padding:18px 0;border-radius:36px;font-size:26px;font-weight:700}
.call .cmute{left:26px;background:#CFE3E1;color:#10303A}
.call .chang{left:198px;background:#C5341F;color:#F9FCFB}
.zone{position:absolute;box-sizing:border-box;background:var(--mist);border-radius:16px;padding:28px 40px}
.zname{font-size:28px;font-weight:700;color:var(--ink)}
.node{position:absolute;box-sizing:border-box;height:144px;background:var(--white);border:3px solid #10303A;border-radius:12px;padding:24px 28px;display:flex;flex-direction:column;gap:8px}
.node p{font-size:26px;color:var(--mid)}
.node.hot{background:#F9D9D1;border-color:#A62C1B}
.node.soft{background:#EAF3F2}
.wire{color:#10303A;border-width:4px}
.wl{position:absolute;margin:0;text-align:center;font-size:28px;font-weight:700}
.src{position:absolute;left:128px;bottom:64px;width:1660px;font-size:24px;color:var(--mid)}
.tb{font-size:32px;color:#10303A;line-height:1.35;width:1664px}
.gap{margin-top:36px}
.list{font-size:32px;line-height:1.35;color:var(--ink);padding-left:36px}
.list li{margin-bottom:14px}
.code{margin-top:32px;background:#10303A;border-radius:12px;padding:28px 40px;display:flex;flex-direction:column;gap:10px}
.code .body{color:#CFE3E1}
.code .mono{font-family:'JetBrains Mono','Courier New',monospace;font-size:28px;color:#F9FCFB}
.slim{margin-top:28px;flex-direction:row;align-items:center;gap:32px;padding:22px 40px}
.state{font-size:152px;margin:20px 0 48px;width:1560px}
.lighttag{color:#F9D9D1;font-size:32px}
.coral .sub{width:1400px}
.c{align-items:center;text-align:center}
.pill{font-size:26px;font-weight:700;background:#F9D9D1;color:#A62C1B;padding:8px 24px;border-radius:24px}
.six{display:grid;grid-template-columns:1fr 1fr;gap:24px 32px}
.stt{background:var(--white);border-radius:12px;padding:20px 32px;display:flex;align-items:center;gap:32px;box-sizing:border-box}
.stx{display:flex;flex-direction:column;gap:6px;flex:1}
.num{font-family:'Jersey 10','Trebuchet MS',sans-serif;font-size:96px;font-weight:400;color:var(--coral);line-height:1}
.res{font-size:28px;font-weight:700;color:var(--ink)}
.note{margin-top:32px;border-left:8px solid #E2472F;padding-left:32px;display:flex;flex-direction:column;gap:10px}
.wd{display:flex;gap:64px;align-items:stretch}
.wall{width:800px;box-sizing:border-box;background:var(--mist);border-radius:16px;padding:36px;display:flex;flex-direction:column;gap:28px}
.wg{background:var(--white);border-radius:32px;box-sizing:border-box;padding:28px 32px;display:flex;flex-direction:column;gap:20px}
.wtop{display:flex;align-items:center;gap:28px}
.wbt{display:flex;gap:16px}
.btn{font-size:28px;font-weight:700;padding:14px 28px;border-radius:32px;background:#F9D9D1;color:#7E2114}
.wbt .dark{background:#10303A;color:#F9FCFB}
.wrow{display:flex;gap:32px;align-items:center}
.small2{width:280px;align-items:center;gap:12px}
.small2 h3{font-size:32px}
.cap{flex:1}
.wst{flex:1;width:auto;justify-content:space-between}
.qs{display:flex;flex-direction:column;gap:20px}
.q{background:var(--white);border-radius:12px;padding:22px 40px;display:flex;align-items:center;gap:40px;box-sizing:border-box}
.ql{flex:1;display:flex;flex-direction:column;gap:4px}
.qr{width:560px;display:flex;flex-direction:column;gap:4px}
.ans{font-size:32px;font-weight:700}
'''
F=lambda n,q:{"family":n,"href":f"https://fonts.googleapis.com/css2?family={q}&display=swap"}
order=["portada","resumen","uso","viaje","conexion","voz","requisitos","limite","riesgos","permisos","personajes","estados","widget","llamada","fases","decisiones"]
idx={"v":5,"createdOnFiles":{"v":1,"at":"2026-12-22T09:52:36Z"},"lists":"css","format":{"v":1,"shared":["project/deck.css"]},"title":"Mascota flotante para OpenClaw: infraestructura, seguridad y diseño","order":order,"cover":"portada",
"sections":{"s1":{"description":"Qué es y cómo se usaría","start":"portada"},"s2":{"description":"Infraestructura: cómo llega un mensaje a OpenClaw","start":"viaje"},"s3":{"description":"Seguridad: riesgos, frenos y permisos","start":"limite"},"s4":{"description":"Diseño: personaje, estados, widget y llamada","start":"personajes"},"s5":{"description":"Fases y decisiones pendientes","start":"fases"}},
"faces":{"jersey-10":F("Jersey 10","Jersey+10"),"dm-sans":F("DM Sans","DM+Sans:wght@400..700"),"jetbrains-mono":F("JetBrains Mono","JetBrains+Mono:wght@400..700")},"designSystems":[]}
def w(p,t): io.open(p,"w",encoding="utf-8",newline="\n").write(t)
w(R+"deck.json",json.dumps(idx,ensure_ascii=False,indent=1)); w(R+"deck.css",css.strip()+"\n")
for k in order: w(R+f"slides/{k}.html",S[k])
base='''*{margin:0}body{font:32px/1.2 sans-serif}body>section{width:1920px!important;height:1080px!important;overflow:hidden!important;box-sizing:border-box!important;position:relative;isolation:isolate}aside{display:none!important}h1{font-size:96px}h2{font-size:64px}h3{font-size:44px}p,li,h1,h2,h3,td,th{overflow-wrap:break-word;text-wrap:pretty}table{width:100%;border-collapse:separate;border-spacing:0;border:solid #0003;border-width:2px 0 0 2px}th,td{padding:.35em .6em;text-align:left;border:solid #0003;border-width:0 2px 2px 0}'''
w(R+"../preview.html",'<!DOCTYPE html><meta charset="utf-8">'+"".join(f'<link rel="stylesheet" href="{f["href"]}">' for f in idx["faces"].values())+f"<style>{base}{css}</style><body>"+"".join(S[k] for k in order))
