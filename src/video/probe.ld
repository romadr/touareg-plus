/* Use the C11 loader layout on P2869. One executable mapping starting at
 * offset zero, one writable mapping, and contiguous ARM relocation tables.
 * Keep loader metadata read-only after relocation, outside the lazy GOT. */
PHDRS
{
    image PT_LOAD FILEHDR PHDRS FLAGS(5);
    state PT_LOAD FLAGS(6);
    dyn PT_DYNAMIC FLAGS(6);
    stack PT_GNU_STACK FLAGS(6);
    ro PT_GNU_RELRO FLAGS(4);
}
SECTIONS
{
    . = SIZEOF_HEADERS;
    .hash : { *(.hash) } :image
    .gnu.hash : { *(.gnu.hash) }
    .dynsym : { *(.dynsym) }
    .dynstr : { *(.dynstr) }
    .gnu.version : { *(.gnu.version) }
    .gnu.version_r : { *(.gnu.version_r) }
    .rel.dyn : { *(.rel.dyn) }
    .rel.plt : { *(.rel.plt) }
    .plt : { *(.plt) }
    .text : { *(.text .text.*) }
    .rodata : { *(.rodata .rodata.*) }
    .ARM.extab : { *(.ARM.extab*) }
    .ARM.exidx : { *(.ARM.exidx*) }
    . = ALIGN(4096);
    .init_array : { KEEP(*(.init_array .init_array.*)) } :state :ro
    .fini_array : { KEEP(*(.fini_array .fini_array.*)) } :state :ro
    .data.rel.ro : { *(.data.rel.ro .data.rel.ro.*) } :state :ro
    .dynamic : { *(.dynamic) } :state :dyn :ro
    .got : { *(.got) } :state :ro
    .relro_pad : { . = ALIGN(4096); } :state :ro
    .got.plt : { *(.got.plt) } :state
    .data : { *(.data .data.*) } :state
    _edata = .;
    .bss : { __bss_start = .; *(.bss .bss.*) *(COMMON) } :state
    _end = .;
}
