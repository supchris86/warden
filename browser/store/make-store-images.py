from PIL import Image, ImageDraw, ImageFont, ImageFilter
S='/home/claude/warden/browser/screenshots/'; D='/home/claude/warden/browser/store/'
import os; os.makedirs(D, exist_ok=True)
BG=(12,16,18); CYAN=(77,208,225); FG=(232,236,238); SUB=(150,164,170)
def font(size, w=600):
    f=ImageFont.truetype('os.path.join(os.path.dirname(__file__), 'Geist.ttf')', size)
    try: f.set_variation_by_axes([w])
    except Exception: pass
    return f
def bg(w,h):
    im=Image.new('RGB',(w,h),BG)
    glow=Image.new('RGB',(w,h),BG); d=ImageDraw.Draw(glow)
    d.ellipse((-w*0.2,-h*0.6,w*0.7,h*0.9),fill=(16,52,60)); d.ellipse((w*0.55,h*0.3,w*1.3,h*1.5),fill=(14,36,44))
    return Image.blend(im, glow.filter(ImageFilter.GaussianBlur(min(w,h)//4)), 0.9)
def icon(size):
    ic=Image.open('/home/claude/warden/docs/icon.png').convert('RGB').resize((size,size),Image.LANCZOS)
    m=Image.new('L',(size,size),0); ImageDraw.Draw(m).rounded_rectangle((0,0,size-1,size-1),radius=size//4.5,fill=255)
    return ic,m
def card(img, radius=22):
    w,h=img.size; m=Image.new('L',(w,h),0); ImageDraw.Draw(m).rounded_rectangle((0,0,w-1,h-1),radius=radius,fill=255)
    return img.convert('RGB'), m
def shadow(base, box, radius=22):
    sh=Image.new('L',base.size,0); ImageDraw.Draw(sh).rounded_rectangle((box[0]+6,box[1]+14,box[2]+6,box[3]+14),radius=radius,fill=150)
    base.paste(Image.new('RGB',base.size,(0,0,0)),(0,0),sh.filter(ImageFilter.GaussianBlur(18)))
def paste_card(base, img, x, y, radius=22):
    i,m=card(img,radius); shadow(base,(x,y,x+i.width,y+i.height),radius)
    ImageDraw.Draw(base).rounded_rectangle((x-1,y-1,x+i.width,y+i.height),radius=radius,outline=(40,48,53),width=2)
    base.paste(i,(x,y),m)
def heading(base, title, sub, y=48, x=None):
    d=ImageDraw.Draw(base); W=base.width
    ft=font(46,700); fs=font(24,450)
    tw=d.textlength(title,font=ft); sw=d.textlength(sub,font=fs)
    d.text(((W-tw)/2 if x is None else x,y),title,font=ft,fill=FG)
    d.text(((W-sw)/2 if x is None else x,y+64),sub,font=fs,fill=SUB)
popup=lambda n: Image.open(S+n+'.png').crop((0,0,380,590))
def three(name, title, sub, names):
    im=bg(1280,800); heading(im,title,sub)
    ims=[popup(n).resize((323,502),Image.LANCZOS) for n in names]
    gap=44; total=sum(i.width for i in ims)+gap*2; x=(1280-total)//2
    for i in ims: paste_card(im,i,x,226); x+=i.width+gap
    im.save(D+name, optimize=True)
# 1, 2: the vault tab
for n,out,t in [('vault-dark','1-vault.png','Your whole vault in a tab'),('watchtower','2-watchtower.png','Watchtower keeps an eye on your passwords')]:
    im=bg(1280,800); heading(im,t,'Every item type, Send, Watchtower, import and export, for Vaultwarden and Bitwarden' if n=='vault-dark' else 'Exposed, reused and weak passwords, missing 2-step logins and more')
    v=Image.open(S+n+'.png').resize((1024,640),Image.LANCZOS).crop((0,0,1024,574))
    paste_card(im,v,128,226,18); im.save(D+out, optimize=True)
three('3-popup.png','Everything in the toolbar','Your vault, cards and settings, one click away',['popup-cards','popup-autofill','popup-security'])
three('4-tools.png','Generator and Send built in','Passwords, passphrases, PINs and usernames; share text and files privately',['popup-generator','popup-history','popup-send-new'])
# 5: on the page
im=bg(1280,800); heading(im,'Fills logins the moment you click','A menu under login fields, and an offer to save what you sign in with')
d=ImageDraw.Draw(im)
# a plain sign-in form (drawn) with Warden's real menu under its field
fx,fy,fw=300,250,680
d.rounded_rectangle((fx,fy,fx+fw,fy+330),radius=22,fill=(255,255,255))
d.text((fx+40,fy+32),'Sign in',font=font(34,700),fill=(20,25,28))
d.text((fx+40,fy+92),'Email',font=font(18,550),fill=(90,100,106))
d.rounded_rectangle((fx+40,fy+120,fx+fw-40,fy+172),radius=12,outline=(0,131,143),width=3,fill='white')
d.text((fx+40,fy+196),'Password',font=font(18,550),fill=(90,100,106))
d.rounded_rectangle((fx+40,fy+224,fx+fw-40,fy+276),radius=12,outline=(210,216,220),width=2,fill='white')
dd=Image.open(S+'menu.png').crop((188,36,444,90)); dd=dd.resize((dd.width*2,dd.height*2),Image.LANCZOS)
im.paste(dd,(fx+40,fy+178))
save=Image.open(S+'save.png').crop((646,10,990,124)); save=save.resize((int(save.width*1.5),int(save.height*1.5)),Image.LANCZOS)
paste_card(im,save,(1280-save.width)//2,620,20)
im.save(D+'5-autofill.png', optimize=True)
# promo tiles
def tile(w,h,name,big):
    im=bg(w,h); d=ImageDraw.Draw(im)
    s=int(h*(0.42 if not big else 0.36)); ic,m=icon(s)
    if not big:
        x=(w-s)//2; y=int(h*0.12); im.paste(ic,(x,y),m)
        ft=font(int(h*0.16),700); t='Warden'; tw=d.textlength(t,font=ft); d.text(((w-tw)/2,y+s+int(h*0.04)),t,font=ft,fill=FG)
        fs=font(int(h*0.075),500); u='Password manager for Brave'; uw=d.textlength(u,font=fs); d.text(((w-uw)/2,y+s+int(h*0.22)),u,font=fs,fill=CYAN)
    else:
        x=80; y=95; im.paste(ic,(x,y),m)
        ft=font(84,700); d.text((x,y+s+30),'Warden',font=ft,fill=FG)
        fs=font(28,500); d.text((x,y+s+132),'Your Vaultwarden vault in Brave',font=fs,fill=CYAN)
        fs2=font(20,450); d.text((x,y+s+176),'Autofill, passkeys, 2-step codes and Send',font=fs2,fill=SUB)
        v=Image.open(S+'vault-dark.png').resize((640,400),Image.LANCZOS)
        paste_card(im,v,w-640-60,(h-400)//2,16)
        p=popup('popup-cards').resize((220,341),Image.LANCZOS); paste_card(im,p,w-640-60-110,(h-341)//2+60,16)
    im.convert('RGB').save(D+name, optimize=True)
tile(440,280,'small-promo-440x280.png',False)
tile(1400,560,'marquee-1400x560.png',True)
for f in sorted(os.listdir(D)):
    i=Image.open(D+f); print(f,i.size,i.mode)
