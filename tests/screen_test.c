void _start(void){
  volatile unsigned *p=(unsigned*)0x44000000;
  for(int y=0;y<272;y++) for(int x=0;x<480;x++) p[y*512+x]= 0xFF000000u | ((x*255/480)<<0) | ((y*255/272)<<8);
  for(;;);
}
