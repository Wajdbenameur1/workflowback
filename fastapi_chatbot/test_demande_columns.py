
from db_chatbot_engine import ChatbotEngine

# Create engine
engine = ChatbotEngine()

# Bypass _find_columns to get all columns directly
if engine.connection:
    with engine.connection.cursor() as cur:
        cur.execute("""
            SELECT column_name
            FROM information_schema.columns
            WHERE table_schema = 'public' AND table_name = 'demande'
            ORDER BY ordinal_position
        """)
        all_columns = [row[0] for row in cur.fetchall()]

    print("="*80)
    print("All columns in the real 'demande' table:")
    print(all_columns)
    print("="*80)

    # Fetch first 3 rows with all columns
    with engine.connection.cursor() as cur:
        col_str = ", ".join([f'"{c}"' for c in all_columns])
        cur.execute(f"SELECT {col_str} FROM demande LIMIT 3;")
        print("\nFirst 3 rows (all columns):")
        rows = [dict(zip(all_columns, r)) for r in cur.fetchall()]
        for i, row in enumerate(rows):
            print(f"\nRow {i+1}:")
            for k, v in row.items():
                print(f"  {k:30} = {v}")
    print("="*80)
else:
    print("No database connection!")
