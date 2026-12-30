#pragma once
#include <cstddef>

size_t big_memory();     // bytes in big blocks that the engine has right now
void give_back_memory(); // asks the phone's memory manager to let go of what it keeps for later
