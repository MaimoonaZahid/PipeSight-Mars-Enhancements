package test.pipeline;

import java.util.ArrayList;
import java.util.List;

import mars.Globals;
import mars.ProgramStatement;
import mars.assembler.Token;
import mars.assembler.TokenList;
import mars.mips.instructions.BasicInstruction;
import mars.mips.instructions.Instruction;
import mars.simulator.pipeline.InstructionInfo;

/** Exhaustive classification and representative semantic tests. */
public class InstructionInfoTest {
    public static void main(String[] args) {
        Globals.initialize(false);
        exhaustiveBasicInstructionClassification();
        representativeExpectations();
        System.out.println("InstructionInfoTest: PASS");
    }

    private static void exhaustiveBasicInstructionClassification() {
        int count = 0;
        for (Object value : Globals.instructionSet.getInstructionList()) {
            if (value instanceof BasicInstruction) {
                BasicInstruction instruction = (BasicInstruction) value;
                check(InstructionInfo.hasExplicitClassification(instruction),
                        "missing explicit classification: " + instruction.getExampleFormat());
                count++;
            }
        }
        check(count > 0, "MARS instruction table was empty");
    }

    private static void representativeExpectations() {
        expect("add", new int[] {1, 2, 3}, new int[] {2, 3}, new int[] {1});
        expect("addi", new int[] {1, 2, 7}, new int[] {2}, new int[] {1});
        expect("and", new int[] {1, 2, 3}, new int[] {2, 3}, new int[] {1});
        expect("sll", new int[] {1, 2, 4}, new int[] {2}, new int[] {1});
        expect("sllv", new int[] {1, 2, 3}, new int[] {2, 3}, new int[] {1});
        expect("lui", new int[] {1, 7}, new int[] {}, new int[] {1});
        expect("lw", new int[] {1, 0, 2}, new int[] {2}, new int[] {1});
        expect("lb", new int[] {1, 0, 2}, new int[] {2}, new int[] {1});
        expect("lwl", new int[] {1, 0, 2}, new int[] {1, 2}, new int[] {1});
        expect("lwr", new int[] {1, 0, 2}, new int[] {1, 2}, new int[] {1});
        expect("sw", new int[] {1, 0, 2}, new int[] {1, 2}, new int[] {});
        expect("sb", new int[] {1, 0, 2}, new int[] {1, 2}, new int[] {});
        expect("sc", new int[] {1, 0, 2}, new int[] {1, 2}, new int[] {1});
        expect("beq", new int[] {1, 2, 4}, new int[] {1, 2}, new int[] {});
        expect("bgez", new int[] {1, 4}, new int[] {1}, new int[] {});
        expect("bgezal", new int[] {1, 4}, new int[] {1}, new int[] {31});
        expect("j", new int[] {4}, new int[] {}, new int[] {});
        expect("jal", new int[] {4}, new int[] {}, new int[] {31});
        expect("jr", new int[] {2}, new int[] {2}, new int[] {});
        expect("jalr", new int[] {2}, new int[] {2}, new int[] {31});
        expect("jalr", new int[] {31, 2}, new int[] {2}, new int[] {31});
        expect("mult", new int[] {1, 2}, new int[] {1, 2}, new int[] {InstructionInfo.HI, InstructionInfo.LO});
        expect("mfhi", new int[] {1}, new int[] {InstructionInfo.HI}, new int[] {1});
        expect("mflo", new int[] {1}, new int[] {InstructionInfo.LO}, new int[] {1});
        expect("mthi", new int[] {1}, new int[] {1}, new int[] {InstructionInfo.HI});
        expect("mtlo", new int[] {1}, new int[] {1}, new int[] {InstructionInfo.LO});
        expect("add.s", new int[] {1, 2, 3}, new int[] {66, 67}, new int[] {65});
        expect("mfc0", new int[] {1, 8}, new int[] {104}, new int[] {1});
        expect("mtc0", new int[] {1, 8}, new int[] {1}, new int[] {104});
        expect("mfc1", new int[] {1, 1}, new int[] {65}, new int[] {1});
        expect("mtc1", new int[] {1, 1}, new int[] {1}, new int[] {65});
        expect("teq", new int[] {1, 2}, new int[] {1, 2}, new int[] {});
        expect("teqi", new int[] {1, 2}, new int[] {1}, new int[] {});
        expect("syscall", new int[] {}, new int[] {2, 4, 5, 6, 7}, new int[] {2});
        expect("nop", new int[] {}, new int[] {}, new int[] {});

        InstructionInfo nop = InstructionInfo.analyze(statement("nop", new int[] {}));
        InstructionInfo load = InstructionInfo.analyze(statement("lw", new int[] {1, 0, 2}));
        check(!intersects(nop.reads, load.writes) && !intersects(nop.writes, load.reads),
                "nop must not create a dependency with lw $t0,0($t1)");
        check(load.isLoad && load.readsMemory && !load.writesMemory, "lw memory flags");
        InstructionInfo store = InstructionInfo.analyze(statement("sw", new int[] {1, 0, 2}));
        check(store.storeDataRegister == 1 && store.addressBaseRegister == 2,
                "sw data/base roles");
    }

    private static void expect(String mnemonic, int[] operands, int[] reads, int[] writes) {
        InstructionInfo info = InstructionInfo.analyze(statement(mnemonic, operands));
        check(info.reads.equals(set(reads)), mnemonic + " reads: " + info.reads);
        check(info.writes.equals(set(writes)), mnemonic + " writes: " + info.writes);
    }

    private static boolean intersects(mars.simulator.pipeline.RegSet left,
                                      mars.simulator.pipeline.RegSet right) {
        for (int register = 0; register < 128; register++) {
            if (left.contains(register) && right.contains(register)) {
                return true;
            }
        }
        return false;
    }

    private static mars.simulator.pipeline.RegSet set(int[] registers) {
        mars.simulator.pipeline.RegSet result = new mars.simulator.pipeline.RegSet();
        for (int register : registers) {
            result = result.add(register);
        }
        return result;
    }

    private static ProgramStatement statement(String mnemonic, int[] operands) {
        ArrayList matches = Globals.instructionSet.matchOperator(mnemonic);
        check(matches != null, "unknown instruction: " + mnemonic);
        BasicInstruction selected = null;
        for (Object value : matches) {
            BasicInstruction candidate = (BasicInstruction) value;
            if (operandCount(candidate) == operands.length) {
                selected = candidate;
                break;
            }
        }
        check(selected != null, "no matching instruction format: " + mnemonic);
        String mask = selected.getOperationMask();
        int binary = 0;
        for (int bit = 0; bit < mask.length(); bit++) {
            char field = mask.charAt(bit);
            int operand = field == 'f' ? 0 : field == 's' ? 1 : field == 't' ? 2 : -1;
            if (operand >= 0 && operand < operands.length) {
                int bitInOperand = mask.lastIndexOf(field) - bit;
                int value = (operands[operand] >> bitInOperand) & 1;
                binary |= value << (31 - bit);
            } else if (field == '1') {
                binary |= 1 << (31 - bit);
            }
        }
        return new ProgramStatement(binary, 0x00400000);
    }

    private static int operandCount(Instruction instruction) {
        TokenList tokens = instruction.getTokenList();
        int count = 0;
        for (int i = 1; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            if (token.getType() != mars.assembler.TokenTypes.LEFT_PAREN
                    && token.getType() != mars.assembler.TokenTypes.RIGHT_PAREN) {
                count++;
            }
        }
        return count;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
