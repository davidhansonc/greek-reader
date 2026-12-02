import math
TC="#C8693A"; BK="#1E1A17"
body=("M30,47 Q30,44 33,42 L38,38 Q41,36 43,38 Q45,41 47,46 Q50,50 56,50 Q66,49 72,50 Q78,51 78,57 Q78,63 74,66 "
      "L73,72 L74,81 L72,81 L70,72 L69,68 L68,72 L68.5,81 L66.5,81 L65.5,72 L64,67 Q56,69 50,66 "
      "L49,81 L47,81 L46.5,67 L45,67 L44.5,81 L42.5,81 L42,65 Q40,60 41,54 Q39,49 36,48.5 Q33,49 31,48.5 Q30,48 30,47 Z")
beard="M33,48.4 L33.6,54.5 L36.2,48.7 Z"
horn="M39.5,38 Q42,25 57,24.5 Q65,25 68.5,30 Q63,27.8 57,28 Q46,29.5 43,38.5 Z"
tail="M77,52 Q80,47 81.5,47.5 Q80.5,51 78,54 Z"
# ridge ticks across horn along midline quadratic
P0,P1,P2=(41.2,38.2),(44,27.2),(57,26.2)
ticks=[]
for t in [0.25,0.45,0.65,0.85]:
    x=(1-t)**2*P0[0]+2*(1-t)*t*P1[0]+t*t*P2[0]; y=(1-t)**2*P0[1]+2*(1-t)*t*P1[1]+t*t*P2[1]
    dx=2*(1-t)*(P1[0]-P0[0])+2*t*(P2[0]-P1[0]); dy=2*(1-t)*(P1[1]-P0[1])+2*t*(P2[1]-P1[1])
    L=math.hypot(dx,dy); nx,ny=-dy/L,dx/L; h=1.3
    ticks.append(f"M{x-nx*h:.2f},{y-ny*h:.2f} L{x+nx*h:.2f},{y+ny*h:.2f}")
incise=["M47.5,50 Q44,56 46,63","M66,52 Q73,56 70.5,64","M41.5,41 Q43,43 42.5,45.5"]+ticks
ground="M26,82 L82,82"
def svg(view="0 0 108 108",clip=False):
    c='<clipPath id="m"><circle cx="54" cy="54" r="36"/></clipPath><g clip-path="url(#m)">' if clip else '<g>'
    s=f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{view}">{c}<rect width="108" height="108" fill="{TC}"/>'
    s+='<g transform="translate(2 3) scale(0.96)">'
    for d in [body,beard,horn,tail]: s+=f'<path d="{d}" fill="{BK}"/>'
    s+=f'<path d="{ground}" stroke="{BK}" stroke-width="1.6" stroke-linecap="round"/>'
    for d in incise: s+=f'<path d="{d}" fill="none" stroke="{TC}" stroke-width="0.6" stroke-linecap="round"/>'
    s+=f'<circle cx="36.3" cy="42" r="1" fill="{TC}"/>'
    s+='</g></g></svg>'; return s
open('goat_bf.svg','w').write(svg())
open('preview.svg','w').write(svg("18 18 72 72",True))
