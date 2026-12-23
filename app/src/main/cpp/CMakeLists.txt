cmake_minimum_required(VERSION 3.22.1)
project("netmanager_arp")

add_executable(arpspoof arp_sender.c)
set_target_properties(arpspoof PROPERTIES OUTPUT_NAME "libarpspoof.so")
